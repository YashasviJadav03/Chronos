package io.chronos.core.model;

import java.time.Instant;

/**
 * Immutable capped exponential backoff retry policy with bounded jitter.
 */
public record RetryPolicy(
        int maxAttempts,
        long baseDelayMs,
        long capDelayMs,
        double jitterRatio
) {
    public static final RetryPolicy DEFAULT = new RetryPolicy(3, 1_000L, 60_000L, 0.2d);

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        if (baseDelayMs <= 0) {
            throw new IllegalArgumentException("baseDelayMs must be > 0");
        }
        if (capDelayMs < baseDelayMs) {
            throw new IllegalArgumentException("capDelayMs must be >= baseDelayMs");
        }
        if (jitterRatio < 0.0d || jitterRatio > 1.0d) {
            throw new IllegalArgumentException("jitterRatio must be in [0.0, 1.0]");
        }
    }

    /**
     * Computes delay in milliseconds for the given 1-based attempt number.
     *
     * @param attempt    1-based attempt count that just failed
     * @param randomUnit value in [0.0, 1.0] used for deterministic jitter in tests
     */
    public long nextDelayMs(int attempt, double randomUnit) {
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be >= 1");
        }
        if (randomUnit < 0.0d || randomUnit > 1.0d) {
            throw new IllegalArgumentException("randomUnit must be in [0.0, 1.0]");
        }
        int shift = Math.min(attempt - 1, 30);
        long raw = baseDelayMs * (1L << shift);
        if (raw < 0 || raw > capDelayMs) {
            raw = capDelayMs;
        }
        double signedJitter = (randomUnit * 2.0d - 1.0d) * jitterRatio;
        long jittered = Math.round(raw * (1.0d + signedJitter));
        return Math.max(0L, Math.min(capDelayMs, jittered));
    }

    public Instant computeAvailableAt(Instant now, int attempt, double randomUnit) {
        return now.plusMillis(nextDelayMs(attempt, randomUnit));
    }
}
