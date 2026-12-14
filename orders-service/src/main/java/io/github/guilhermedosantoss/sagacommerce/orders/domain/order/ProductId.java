package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.util.Objects;
import java.util.UUID;

/** Identity of a catalogue product, owned by the Inventory Service and opaque to Orders. */
public record ProductId(UUID value) {

    public ProductId {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
