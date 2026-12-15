package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Objects;

/** A definitive answer of the provider. */
public sealed interface PaymentDecision {

    record Approved(String providerReference) implements PaymentDecision {
        public Approved {
            Objects.requireNonNull(providerReference, "providerReference");
        }
    }

    record Declined(DenialReason reason) implements PaymentDecision {
        public Declined {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
