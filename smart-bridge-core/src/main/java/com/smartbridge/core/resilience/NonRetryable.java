package com.smartbridge.core.resilience;

/**
 * Marks an exception that repeating the same call cannot fix (for example duplicate Patients,
 * or a stale version). {@link RetryPolicy} checks this before any configured retry condition,
 * so no caller can retry a marked exception by accident.
 */
public interface NonRetryable {

    /** True if {@code e} or anything in its cause chain is marked {@link NonRetryable}. */
    static boolean isMarked(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof NonRetryable) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
