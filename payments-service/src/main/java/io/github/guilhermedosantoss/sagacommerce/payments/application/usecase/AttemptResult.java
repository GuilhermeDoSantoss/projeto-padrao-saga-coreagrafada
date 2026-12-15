package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import java.util.Objects;

/**
 * What the provider said in one attempt: a definitive decision, or nothing reliable. Both {@link Uncertain} and
 * {@link Failed} leave the payment {@code UNKNOWN} and are reconciled with the same idempotency key (INV-09).
 */
public sealed interface AttemptResult {

    record Decided(PaymentDecision decision) implements AttemptResult {
        public Decided {
            Objects.requireNonNull(decision, "decision");
        }
    }

    /** A classified uncertain outcome ({@code ProviderCallException}): timeout, unavailable, lost answer. */
    record Uncertain(String error) implements AttemptResult {
        public Uncertain {
            Objects.requireNonNull(error, "error");
        }
    }

    /**
     * The provider call failed in a way nobody classified (a bug, an unexpected response). The provider may or may
     * not have decided, so the outcome is as unknown as a timeout; the difference is that a human must look at once.
     */
    record Failed(String error) implements AttemptResult {
        public Failed {
            Objects.requireNonNull(error, "error");
        }
    }
}
