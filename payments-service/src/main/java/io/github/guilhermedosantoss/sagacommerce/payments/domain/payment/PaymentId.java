package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Objects;
import java.util.UUID;

/** Identity value object (UUID, canonical form on the wire). */
public record PaymentId(UUID value) {

    public PaymentId {
        Objects.requireNonNull(value, "PaymentId");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
