package io.chronos.core.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RetryPolicyTest {

    @Test
    void computesExponentialBackoffWithCapAndDeterministicJitter() {
        RetryPolicy policy = new RetryPolicy(5, 1_000L, 5_000L, 0.2d);

        // randomUnit = 0.5 -> zero jitter
        assertEquals(1_000L, policy.nextDelayMs(1, 0.5d));
        assertEquals(2_000L, policy.nextDelayMs(2, 0.5d));
        assertEquals(4_000L, policy.nextDelayMs(3, 0.5d));
        assertEquals(5_000L, policy.nextDelayMs(4, 0.5d)); // capped at 5000ms
        assertEquals(5_000L, policy.nextDelayMs(10, 1.0d)); // clamped to cap

        // randomUnit = 0.0 -> -20% jitter
        assertEquals(800L, policy.nextDelayMs(1, 0.0d));
        // randomUnit = 1.0 -> +20% jitter
        assertEquals(1_200L, policy.nextDelayMs(1, 1.0d));

        Instant now = Instant.parse("2026-12-14T12:00:00Z");
        assertEquals(now.plusMillis(2_000L), policy.computeAvailableAt(now, 2, 0.5d));
    }

    @Test
    void rejectsInvalidPolicyParameters() {
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(0, 1000, 5000, 0.1));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(3, 0, 5000, 0.1));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(3, 2000, 1000, 0.1));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(3, 1000, 5000, 1.5));
    }
}
