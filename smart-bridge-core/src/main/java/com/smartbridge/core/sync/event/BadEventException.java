package com.smartbridge.core.sync.event;

import com.smartbridge.core.resilience.NonRetryable;

/**
 * An event that can never be processed as it is (missing or invalid data). It is logged and
 * skipped, so it cannot block the cursor; an outage is different and holds the cursor (T3.6b).
 */
public class BadEventException extends Exception implements NonRetryable {

    public BadEventException(String message) {
        super(message);
    }

    public BadEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
