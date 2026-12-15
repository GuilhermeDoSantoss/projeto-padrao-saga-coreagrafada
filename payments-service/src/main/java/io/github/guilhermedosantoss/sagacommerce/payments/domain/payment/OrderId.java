package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Objects;
import java.util.UUID;

/** Identity value object (UUID, canonical form on the wire). */
public record OrderId(UUID value) {

    public OrderId {
        Objects.requireNonNull(value, "OrderId");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
