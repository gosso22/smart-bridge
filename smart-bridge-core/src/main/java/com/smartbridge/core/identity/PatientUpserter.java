package com.smartbridge.core.identity;

import ca.uhn.fhir.rest.api.MethodOutcome;
import com.smartbridge.core.client.DuplicatePatientException;
import com.smartbridge.core.client.FHIRClientException;
import com.smartbridge.core.client.PatientVersionConflictException;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import org.hl7.fhir.r4.model.Patient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The one write path for Patients from any source: find by an identifier, then create,
 * merge-and-update, or leave unchanged. Re-sending the same person never makes a second
 * Patient, and a second source never overwrites the first (spec §6.1, WP1).
 */
@Service
public class PatientUpserter {

    private static final Logger logger = LoggerFactory.getLogger(PatientUpserter.class);
    static final int MAX_VERSION_RETRIES = 3;

    public enum Outcome { CREATED, UPDATED, UNCHANGED }

    public record Result(String patientId, Outcome outcome) {
    }

    private final ResilientFHIRClient fhir;

    public PatientUpserter(ResilientFHIRClient fhir) {
        this.fhir = fhir;
    }

    /**
     * @param system   identifier system to find the Patient by (see FHIRIdentifierSystems)
     * @param value    identifier value
     * @param incoming the Patient built from the source; it must already carry
     *                 {@code system|value} as an identifier, so a created Patient can be
     *                 found again by the same key
     * @throws DuplicatePatientException if two or more Patients carry the identifier
     */
    public Result upsert(String system, String value, Patient incoming) throws Exception {
        if (system == null || system.isBlank() || value == null || value.isBlank()) {
            throw new IllegalArgumentException("Identifier system and value are required for an upsert");
        }
        if (incoming == null) {
            throw new IllegalArgumentException("Patient is required for an upsert");
        }
        boolean carriesKey = incoming.getIdentifier().stream()
            .anyMatch(i -> system.equals(i.getSystem()) && value.equals(i.getValue()));
        if (!carriesKey) {
            throw new IllegalArgumentException(
                "Patient must carry the identifier it is keyed on (system " + system + ")");
        }

        for (int attempt = 1; attempt <= MAX_VERSION_RETRIES; attempt++) {
            List<Patient> found = fhir.searchPatientsByIdentifier(system, value);

            if (found.size() > 1) {
                throw new DuplicatePatientException(system, found.size());
            }

            if (found.isEmpty()) {
                Patient toCreate = incoming.copy();
                toCreate.setId((String) null);
                MethodOutcome outcome = fhir.createPatient(toCreate);
                String id = idPart(outcome);
                logger.info("Patient created: {} (key system {})", id, system);
                return new Result(id, Outcome.CREATED);
            }

            Patient existing = found.get(0);
            String id = existing.getIdElement().getIdPart();
            Patient merged = PatientMerger.merge(existing, incoming);
            if (!PatientMerger.adds(existing, merged)) {
                return new Result(id, Outcome.UNCHANGED);
            }

            try {
                fhir.updatePatientIfMatch(merged, existing.getMeta().getVersionId());
                logger.info("Patient updated: {} (key system {})", id, system);
                return new Result(id, Outcome.UPDATED);
            } catch (Exception e) {
                if (findCause(e, PatientVersionConflictException.class) == null) {
                    throw e;
                }
                logger.warn("Patient {} changed during the update (attempt {}/{}); reading it again",
                    id, attempt, MAX_VERSION_RETRIES);
            }
        }
        throw new FHIRClientException("Patient kept changing on the server; gave up after "
            + MAX_VERSION_RETRIES + " attempts (key system " + system + ")");
    }

    private static String idPart(MethodOutcome outcome) {
        if (outcome == null || outcome.getId() == null) {
            throw new FHIRClientException("The FHIR server did not return an id for the created Patient");
        }
        return outcome.getId().getIdPart();
    }

    private static <T extends Throwable> T findCause(Throwable e, Class<T> type) {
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
