package com.smartbridge.core.client;

import com.smartbridge.core.resilience.NonRetryable;

/**
 * More than one Patient carries the same identifier. Retrying cannot fix this; the
 * duplicates must be merged or removed first. The identifier value is deliberately left
 * out of the message so it never reaches the logs.
 */
public class DuplicatePatientException extends FHIRClientException implements NonRetryable {

    private final String system;
    private final int count;

    public DuplicatePatientException(String system, int count) {
        super("Found " + count + " Patients with the same identifier (system " + system
            + "). Remove the duplicates before syncing this person again.");
        this.system = system;
        this.count = count;
    }

    public String getSystem() {
        return system;
    }

    public int getCount() {
        return count;
    }
}
