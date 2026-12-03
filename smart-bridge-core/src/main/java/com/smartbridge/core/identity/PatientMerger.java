package com.smartbridge.core.identity;

import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Patient;

import java.util.HashSet;
import java.util.Set;

/**
 * Merges a Patient from a new source into the Patient already on the server (spec §6.1,
 * decision D2, 2026-12-03):
 *
 * <ul>
 *   <li>The first source keeps the demographics. Name, sex, birth date and address are taken
 *       from {@code incoming} only when {@code existing} has none.</li>
 *   <li>Identifiers, phones and source tags are a union. Nothing is ever removed.</li>
 * </ul>
 *
 * Pure function: neither argument is modified.
 */
public final class PatientMerger {

    private PatientMerger() {
    }

    public static Patient merge(Patient existing, Patient incoming) {
        Patient merged = existing.copy();
        if (incoming == null) {
            return merged;
        }

        Set<String> identifierKeys = new HashSet<>();
        merged.getIdentifier().forEach(i -> identifierKeys.add(key(i)));
        for (Identifier i : incoming.getIdentifier()) {
            if (i.hasSystem() && i.hasValue() && identifierKeys.add(key(i))) {
                merged.addIdentifier(i.copy());
            }
        }

        Set<String> telecomKeys = new HashSet<>();
        merged.getTelecom().forEach(t -> telecomKeys.add(key(t)));
        for (ContactPoint t : incoming.getTelecom()) {
            if (t.hasValue() && telecomKeys.add(key(t))) {
                merged.addTelecom(t.copy());
            }
        }

        if (!merged.hasName() && incoming.hasName()) {
            incoming.getName().forEach(n -> merged.addName(n.copy()));
        }
        if (!merged.hasGender() && incoming.hasGender()) {
            merged.setGender(incoming.getGender());
        }
        if (!merged.hasBirthDate() && incoming.hasBirthDate()) {
            merged.setBirthDateElement(incoming.getBirthDateElement().copy());
        }
        if (!merged.hasAddress() && incoming.hasAddress()) {
            incoming.getAddress().forEach(a -> merged.addAddress(a.copy()));
        }

        if (incoming.hasMeta()) {
            Set<String> tagKeys = new HashSet<>();
            merged.getMeta().getTag().forEach(c -> tagKeys.add(key(c)));
            for (Coding tag : incoming.getMeta().getTag()) {
                if (tagKeys.add(key(tag))) {
                    merged.getMeta().addTag(tag.copy());
                }
            }
        }

        // meta.source names the writer of the current version. It follows the incoming record
        // only when this merge changes something; on its own it never makes a new version, so
        // re-syncing a record last written by the other system stays UNCHANGED (WP2, T2.3).
        if (adds(existing, merged) && incoming.hasMeta() && incoming.getMeta().hasSource()) {
            merged.getMeta().setSource(incoming.getMeta().getSource());
        }
        return merged;
    }

    /** True when {@code merged} differs from {@code existing}, so an update must be sent. */
    public static boolean adds(Patient existing, Patient merged) {
        return !existing.equalsDeep(merged);
    }

    private static String key(Identifier i) {
        return i.getSystem() + "|" + i.getValue();
    }

    private static String key(ContactPoint t) {
        String value = t.getValue();
        if (t.getSystem() == ContactPoint.ContactPointSystem.PHONE) {
            value = PhoneNumbers.toE164(value).orElse(value);
        }
        return t.getSystem() + "|" + value;
    }

    private static String key(Coding c) {
        return c.getSystem() + "|" + c.getCode();
    }
}
