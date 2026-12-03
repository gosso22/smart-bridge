package com.smartbridge.core.resilience;

import com.smartbridge.core.client.DuplicatePatientException;
import com.smartbridge.core.client.PatientVersionConflictException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** T1.6: exceptions that a repeat cannot fix are tried once, whatever the policy's own condition says. */
class NonRetryableTest {

    private final RetryPolicy alwaysRetry = new RetryPolicy.Builder("test")
        .maxAttempts(3)
        .initialDelay(Duration.ofMillis(1))
        .maxDelay(Duration.ofMillis(2))
        .retryCondition(e -> true)
        .build();

    @Test
    void duplicateIsTriedOnceEvenWhenWrapped() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(Exception.class, () -> alwaysRetry.execute(() -> {
            calls.incrementAndGet();
            throw new RuntimeException(new RuntimeException(new DuplicatePatientException("s", 2)));
        }));
        assertEquals(1, calls.get());
    }

    @Test
    void versionConflictIsTriedOnce() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(Exception.class, () -> alwaysRetry.execute(() -> {
            calls.incrementAndGet();
            throw new PatientVersionConflictException("7", null);
        }));
        assertEquals(1, calls.get());
    }

    @Test
    void ordinaryFailuresAreStillRetried() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(Exception.class, () -> alwaysRetry.execute(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("timeout");
        }));
        assertEquals(3, calls.get());
    }

    @Test
    void isMarkedWalksTheCauseChain() {
        assertTrue(NonRetryable.isMarked(new RuntimeException(new DuplicatePatientException("s", 2))));
        assertFalse(NonRetryable.isMarked(new RuntimeException(new IllegalStateException())));
        assertFalse(NonRetryable.isMarked(null));
    }
}
