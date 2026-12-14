package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.util.Objects;
import java.util.UUID;

/** Identity of a payment, owned by the Payments Service and recorded on the order. */
public record PaymentId(UUID value) {

    public PaymentId {
        Objects.requireNonNull(value, "value");
    }
}
