package com.smartbridge.core.client;

import com.smartbridge.core.resilience.NonRetryable;

/**
 * A resource changed on the server after we read it (HTTP 409 or 412 on a versioned update).
 * Resending cannot succeed, so the retry policy skips it; the upsert reads it again instead.
 */
public class VersionConflictException extends FHIRClientException implements NonRetryable {

    public VersionConflictException(String reference, Throwable cause) {
        super(reference + " changed on the server during the update", cause);
    }
}
