package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import java.util.Objects;

/** Answer of a status query for an idempotency key. */
public sealed interface ProviderStatus {

    /** The provider already decided this key. */
    record Found(PaymentDecision decision) implements ProviderStatus {
        public Found {
            Objects.requireNonNull(decision, "decision");
        }
    }

    /** The provider never processed this key: authorizing again with the same key is safe. */
    record NotFound() implements ProviderStatus {}
}
