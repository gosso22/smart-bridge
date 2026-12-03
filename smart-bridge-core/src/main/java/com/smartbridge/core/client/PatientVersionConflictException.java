package com.smartbridge.core.client;

import com.smartbridge.core.resilience.NonRetryable;

/**
 * The Patient changed on the server after we read it (HTTP 409 or 412 on a versioned
 * update). Resending the same request cannot succeed, so the retry policy skips it; the
 * upsert re-reads the Patient and merges again instead.
 */
public class PatientVersionConflictException extends FHIRClientException implements NonRetryable {

    public PatientVersionConflictException(String patientId, Throwable cause) {
        super("Patient " + patientId + " changed on the server during the update", cause);
    }
}
