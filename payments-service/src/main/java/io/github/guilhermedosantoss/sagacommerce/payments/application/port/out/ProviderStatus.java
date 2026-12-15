package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import java.util.Objects;

/** Answer of a status query for an idempotency key. */
public sealed interface ProviderStatus {

    /**
     * The provider already decided this key, for {@code amountCents}. The amount lets the caller refuse a decision
     * recorded for another amount instead of accepting it (final review, A-F3).
     */
    record Found(PaymentDecision decision, long amountCents) implements ProviderStatus {
        public Found {
            Objects.requireNonNull(decision, "decision");
            if (amountCents <= 0) {
                throw new IllegalArgumentException("amountCents must be positive");
            }
        }
    }

    /** The provider never processed this key: authorizing again with the same key is safe. */
    record NotFound() implements ProviderStatus {}
}
