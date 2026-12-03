package com.smartbridge.core.upsert;

import ca.uhn.fhir.rest.api.MethodOutcome;
import com.smartbridge.core.client.DuplicateResourceException;
import com.smartbridge.core.client.FHIRClientException;
import com.smartbridge.core.client.VersionConflictException;
import com.smartbridge.core.identity.PatientUpserter.Outcome;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Meta;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.RiskAssessment;
import org.hl7.fhir.r4.model.ServiceRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The one write path for the clinical resources built from UCS events (WP6, T6.3): Encounter,
 * Observation, RiskAssessment, Condition and ServiceRequest. Find by an identifier, then create,
 * update, or leave unchanged, so a re-synced event never makes a second resource.
 *
 * <p>Unlike a Patient, these resources have one source: the event that made them. A re-sent event
 * replaces the content. Two things are kept from the stored version (spec §6.6 rules 2 and 5):
 * the origin tags are a union, and {@code meta.source} only follows the incoming record when the
 * content changes, so a difference only in {@code meta} never makes a new version.
 */
@Service
public class ResourceUpserter {

    private static final Logger logger = LoggerFactory.getLogger(ResourceUpserter.class);
    static final int MAX_VERSION_RETRIES = 3;

    public record Result(String id, Outcome outcome) {
    }

    private final ResilientFHIRClient fhir;

    public ResourceUpserter(ResilientFHIRClient fhir) {
        this.fhir = fhir;
    }

    /**
     * @param incoming the resource built from the event; it must already carry {@code system|value}
     *                 as an identifier, so a created resource can be found again by the same key
     * @throws DuplicateResourceException if two or more resources of the type carry the identifier
     */
    public <T extends DomainResource> Result upsert(String system, String value, T incoming) throws Exception {
        if (system == null || system.isBlank() || value == null || value.isBlank()) {
            throw new IllegalArgumentException("Identifier system and value are required for an upsert");
        }
        if (incoming == null) {
            throw new IllegalArgumentException("A resource is required for an upsert");
        }
        boolean carriesKey = identifiers(incoming).stream()
            .anyMatch(i -> system.equals(i.getSystem()) && value.equals(i.getValue()));
        if (!carriesKey) {
            throw new IllegalArgumentException(incoming.fhirType()
                + " must carry the identifier it is keyed on (system " + system + ")");
        }
        @SuppressWarnings("unchecked")
        Class<T> type = (Class<T>) incoming.getClass();

        for (int attempt = 1; attempt <= MAX_VERSION_RETRIES; attempt++) {
            List<T> found = fhir.searchByIdentifier(type, system, value);
            if (found.size() > 1) {
                throw new DuplicateResourceException(incoming.fhirType(), system, found.size());
            }
            if (found.isEmpty()) {
                @SuppressWarnings("unchecked")
                T toCreate = (T) incoming.copy();
                toCreate.setId((String) null);
                String id = idPart(fhir.create(toCreate), incoming.fhirType());
                logger.info("{} created: {} (key system {})", incoming.fhirType(), id, system);
                return new Result(id, Outcome.CREATED);
            }

            T existing = found.get(0);
            String id = existing.getIdElement().getIdPart();
            T next = next(existing, incoming);
            if (sameContent(existing, next)) {
                return new Result(id, Outcome.UNCHANGED);
            }
            try {
                fhir.updateIfMatch(next, existing.getMeta().getVersionId());
                logger.info("{} updated: {} (key system {})", incoming.fhirType(), id, system);
                return new Result(id, Outcome.UPDATED);
            } catch (Exception e) {
                if (findCause(e, VersionConflictException.class) == null) {
                    throw e;
                }
                logger.warn("{}/{} changed during the update (attempt {}/{}); reading it again",
                    incoming.fhirType(), id, attempt, MAX_VERSION_RETRIES);
            }
        }
        throw new FHIRClientException(incoming.fhirType() + " kept changing on the server; gave up after "
            + MAX_VERSION_RETRIES + " attempts (key system " + system + ")");
    }

    /**
     * What the stored resource should become: the incoming content under the stored id, with the
     * union of origin tags. {@code meta.source} follows the incoming record only if the content changes.
     */
    @SuppressWarnings("unchecked")
    static <T extends DomainResource> T next(T existing, T incoming) {
        T next = (T) incoming.copy();
        next.setId(existing.getIdElement().toUnqualifiedVersionless());
        Meta meta = new Meta();
        Set<String> keys = new HashSet<>();
        for (Coding tag : existing.getMeta().getTag()) {
            if (keys.add(key(tag))) {
                meta.addTag(tag.copy());
            }
        }
        for (Coding tag : incoming.getMeta().getTag()) {
            if (keys.add(key(tag))) {
                meta.addTag(tag.copy());
            }
        }
        next.setMeta(meta);
        T contentOnly = (T) next.copy();
        if (sameContent(existing, contentOnly)) {
            meta.setSource(existing.getMeta().getSource());
        } else {
            meta.setSource(incoming.getMeta().getSource());
        }
        return next;
    }

    /** Equal apart from id, version, last-updated time and source: no new version is needed. */
    static boolean sameContent(DomainResource a, DomainResource b) {
        return comparable(a).equalsDeep(comparable(b));
    }

    private static DomainResource comparable(DomainResource r) {
        DomainResource c = r.copy();
        c.setId((String) null);
        Meta meta = new Meta();
        r.getMeta().getTag().forEach(t -> meta.addTag(t.copy()));
        c.setMeta(meta);
        return c;
    }

    static List<Identifier> identifiers(DomainResource r) {
        if (r instanceof Encounter e) {
            return e.getIdentifier();
        }
        if (r instanceof Observation o) {
            return o.getIdentifier();
        }
        if (r instanceof RiskAssessment ra) {
            return ra.getIdentifier();
        }
        if (r instanceof Condition c) {
            return c.getIdentifier();
        }
        if (r instanceof ServiceRequest sr) {
            return sr.getIdentifier();
        }
        throw new IllegalArgumentException("Upsert is not defined for " + r.fhirType()
            + " (Patients go through PatientUpserter)");
    }

    private static String key(Coding c) {
        return c.getSystem() + "|" + c.getCode();
    }

    private static String idPart(MethodOutcome outcome, String type) {
        if (outcome == null || outcome.getId() == null) {
            throw new FHIRClientException("The FHIR server did not return an id for the created " + type);
        }
        return outcome.getId().getIdPart();
    }

    private static <E extends Throwable> E findCause(Throwable e, Class<E> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }
}
