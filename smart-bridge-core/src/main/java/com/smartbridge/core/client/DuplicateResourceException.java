package com.smartbridge.core.client;

import com.smartbridge.core.resilience.NonRetryable;

/**
 * More than one resource of a type carries the same identifier. Retrying cannot fix this; the
 * duplicates must be removed first. The identifier value is left out so it never reaches the logs.
 */
public class DuplicateResourceException extends FHIRClientException implements NonRetryable {

    public DuplicateResourceException(String type, String system, int count) {
        super("Found " + count + " " + type + " resources with the same identifier (system " + system
            + "). Remove the duplicates before syncing this record again.");
    }
}
