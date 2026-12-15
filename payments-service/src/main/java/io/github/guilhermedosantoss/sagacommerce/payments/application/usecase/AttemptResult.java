package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import java.util.Objects;

/** What the provider said in one attempt: a definitive decision, or nothing reliable. */
public sealed interface AttemptResult {

    record Decided(PaymentDecision decision) implements AttemptResult {
        public Decided {
            Objects.requireNonNull(decision, "decision");
        }
    }

    record Uncertain(String error) implements AttemptResult {
        public Uncertain {
            Objects.requireNonNull(error, "error");
        }
    }
}
