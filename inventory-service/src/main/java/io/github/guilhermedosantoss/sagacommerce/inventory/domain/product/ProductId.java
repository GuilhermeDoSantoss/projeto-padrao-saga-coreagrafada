package io.github.guilhermedosantoss.sagacommerce.inventory.domain.product;

import java.util.Objects;
import java.util.UUID;

/** Identity of a product (UUIDv7 when created by this service, ADR-003). */
public record ProductId(UUID value) {

    public ProductId {
        Objects.requireNonNull(value, "product id");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
