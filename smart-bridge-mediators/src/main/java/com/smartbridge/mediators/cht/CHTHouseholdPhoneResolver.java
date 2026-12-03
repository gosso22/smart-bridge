package com.smartbridge.mediators.cht;

import com.smartbridge.core.identity.PhoneNumbers;
import com.smartbridge.core.interfaces.MediatorException;
import com.smartbridge.core.model.cht.CHTContact;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Finds the phone number a person should carry. In CHT only the household head has a phone, so
 * a member's phone is found by person, then {@code parent._id} (the household), then that
 * household's {@code contact._id} (the head), then the head's {@code phone}.
 *
 * <p>One instance serves one batch: each household and each head is fetched at most once and
 * the answer, including "not found", is remembered. Create a new instance for the next batch.
 * A missing household, missing head or missing phone gives an empty result, never an error.
 * A failed fetch (CHT down, login refused) is thrown, so the batch fails instead of
 * quietly writing a Patient without a phone.</p>
 */
public class CHTHouseholdPhoneResolver {

    private final CHTApiClient chtApiClient;
    /** household id to head id; empty when the household or its head is missing. */
    private final Map<String, Optional<String>> headByHousehold = new HashMap<>();
    /** head id to E.164 phone; empty when the head or the phone is missing. */
    private final Map<String, Optional<String>> phoneByHead = new HashMap<>();

    public CHTHouseholdPhoneResolver(CHTApiClient chtApiClient) {
        this.chtApiClient = chtApiClient;
    }

    /**
     * @return the person's own phone as E.164 if they have a usable one, otherwise the household
     *         head's phone as E.164, otherwise empty
     */
    public Optional<String> resolve(CHTContact contact) throws MediatorException {
        Optional<String> own = PhoneNumbers.toE164(contact.getPhone());
        if (own.isPresent()) {
            return own;
        }
        if (contact.getParent() == null || isBlank(contact.getParent().getId())) {
            return Optional.empty();
        }
        Optional<String> headId = headOf(contact.getParent().getId());
        if (headId.isEmpty()) {
            return Optional.empty();
        }
        return phoneOf(headId.get());
    }

    private Optional<String> headOf(String householdId) throws MediatorException {
        Optional<String> cached = headByHousehold.get(householdId);
        if (cached != null) {
            return cached;
        }
        Optional<String> headId = chtApiClient.getDocument(householdId)
            .map(doc -> doc.get("contact"))
            .filter(Map.class::isInstance)
            .map(contact -> ((Map<?, ?>) contact).get("_id"))
            .filter(String.class::isInstance)
            .map(String.class::cast)
            .filter(id -> !id.isBlank());
        headByHousehold.put(householdId, headId);
        return headId;
    }

    private Optional<String> phoneOf(String headId) throws MediatorException {
        Optional<String> cached = phoneByHead.get(headId);
        if (cached != null) {
            return cached;
        }
        Optional<String> phone = chtApiClient.getDocument(headId)
            .map(doc -> doc.get("phone"))
            .filter(String.class::isInstance)
            .map(String.class::cast)
            .flatMap(PhoneNumbers::toE164);
        phoneByHead.put(headId, phone);
        return phone;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
