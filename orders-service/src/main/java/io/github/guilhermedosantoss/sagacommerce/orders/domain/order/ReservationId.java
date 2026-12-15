package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.util.Objects;
import java.util.UUID;

/** Identity of the stock reservation, owned by the Inventory Service and recorded on the order. */
public record ReservationId(UUID value) {

    public ReservationId {
        Objects.requireNonNull(value, "value");
    }
}
