package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

import java.util.Objects;
import java.util.UUID;

/** Identity of a reservation decision, accepted or rejected (UUIDv7, ADR-003). */
public record ReservationId(UUID value) {

    public ReservationId {
        Objects.requireNonNull(value, "reservation id");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
