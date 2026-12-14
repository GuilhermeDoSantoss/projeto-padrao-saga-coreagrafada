package io.github.guilhermedosantoss.sagacommerce.messaging.support;

import java.time.Duration;
import java.util.Objects;

/**
 * Exponential backoff capped at a maximum delay: {@code initial × 2^(attempt - 1)}, never above
 * {@code max}.
 *
 * @param initial delay before the second attempt; must be positive
 * @param max upper bound for any delay; must be greater than or equal to {@code initial}
 */
public record ExponentialBackoff(Duration initial, Duration max) {

    /** Doubling more than this many times always exceeds any realistic cap. */
    private static final int MAX_SHIFT = 30;

    public ExponentialBackoff {
        Objects.requireNonNull(initial, "initial");
        Objects.requireNonNull(max, "max");
        if (initial.isZero() || initial.isNegative()) {
            throw new IllegalArgumentException("initial backoff must be positive: " + initial);
        }
        if (max.compareTo(initial) < 0) {
            throw new IllegalArgumentException(
                    "max backoff (" + max + ") must be >= initial backoff (" + initial + ")");
        }
    }

    /**
     * Returns the delay to wait after the given failed attempt.
     *
     * @param failedAttempt 1-based number of the attempt that just failed
     */
    public Duration delayAfter(int failedAttempt) {
        if (failedAttempt < 1) {
            throw new IllegalArgumentException("failedAttempt must be >= 1: " + failedAttempt);
        }
        int shift = Math.min(failedAttempt - 1, MAX_SHIFT);
        long initialMillis = initial.toMillis();
        long maxMillis = max.toMillis();
        if (initialMillis > (maxMillis >> shift)) {
            return max;
        }
        return Duration.ofMillis(Math.min(initialMillis << shift, maxMillis));
    }
}
