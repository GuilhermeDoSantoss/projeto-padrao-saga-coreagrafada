package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * When to reconcile an {@code UNKNOWN} payment again: exponential from {@code initialDelay} to {@code maxDelay}
 * (ADR-014: 5s to 5 min locally), and when to ask a human ({@code manualReviewAfter}, 30 min). The payment keeps
 * reconciling after the flag: there is no deadline that turns an unknown payment into a refusal (INV-09).
 */
public record UnknownRetryPolicy(Duration initialDelay, Duration maxDelay, Duration manualReviewAfter) {

    public UnknownRetryPolicy {
        Objects.requireNonNull(initialDelay, "initialDelay");
        Objects.requireNonNull(maxDelay, "maxDelay");
        Objects.requireNonNull(manualReviewAfter, "manualReviewAfter");
        if (initialDelay.isNegative() || initialDelay.isZero() || maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("retry delays must be positive and maxDelay >= initialDelay");
        }
    }

    /** Delay after the {@code attempt}-th attempt (1-based) ended without a decision. */
    public Duration delayAfter(int attempt) {
        int exponent = Math.max(0, Math.min(attempt - 1, 30));
        Duration delay = initialDelay.multipliedBy(1L << exponent);
        return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
    }

    public boolean needsManualReview(Instant createdAt, Instant now) {
        return !createdAt.plus(manualReviewAfter).isAfter(now);
    }
}
