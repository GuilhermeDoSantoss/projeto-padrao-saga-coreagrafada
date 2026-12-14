package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

import java.util.Objects;
import java.util.UUID;

/** Identity of the order a reservation decides on; owned by Orders, only referenced here. */
public record OrderId(UUID value) {

    public OrderId {
        Objects.requireNonNull(value, "order id");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
