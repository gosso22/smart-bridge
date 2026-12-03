package com.smartbridge.core.identity;

import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Patient;

import java.util.List;
import java.util.Optional;

/**
 * The link rule (spec §6.1, T1.5): which identifier a Patient is upserted on.
 *
 * <ol>
 *   <li>The CHT uuid, when the Patient carries one. A UCS client registered through
 *       "Search other regions" carries it, so it lands on Amina's existing Patient instead
 *       of creating a second one.</li>
 *   <li>Otherwise the UCS {@code baseEntityId}.</li>
 * </ol>
 *
 * Every source uses this same order, so CHT and UCS always agree on the key for one person.
 */
public final class PatientKeys {

    static final List<String> PRIORITY = List.of(
        FHIRIdentifierSystems.CHT_UUID,
        FHIRIdentifierSystems.BASE_ENTITY_ID);

    private PatientKeys() {
    }

    public static Optional<Identifier> upsertKey(Patient patient) {
        if (patient == null) {
            return Optional.empty();
        }
        for (String system : PRIORITY) {
            Optional<Identifier> found = patient.getIdentifier().stream()
                .filter(i -> system.equals(i.getSystem()) && i.hasValue() && !i.getValue().isBlank())
                .findFirst();
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }
}
