package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Objects;
import java.util.UUID;

/** Identity value object (UUID, canonical form on the wire). */
public record ReservationId(UUID value) {

    public ReservationId {
        Objects.requireNonNull(value, "ReservationId");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
