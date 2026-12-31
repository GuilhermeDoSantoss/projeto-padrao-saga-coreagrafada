package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Objects;

/** A definitive answer of the provider. */
public sealed interface PaymentDecision {

    record Approved(String providerReference) implements PaymentDecision {

        /** Longest reference the {@code provider_reference} column stores. */
        public static final int MAX_REFERENCE_LENGTH = 64;

        public Approved {
            Objects.requireNonNull(providerReference, "providerReference");
            if (providerReference.isBlank() || providerReference.length() > MAX_REFERENCE_LENGTH) {
                // refused where the answer is read: accepted, it would fail on every save, and an authorized payment
                // would stay PROCESSING for ever instead of going to manual review
                throw new IllegalArgumentException(
                        "providerReference must have 1 to " + MAX_REFERENCE_LENGTH + " characters");
            }
        }
    }

    record Declined(DenialReason reason) implements PaymentDecision {
        public Declined {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
