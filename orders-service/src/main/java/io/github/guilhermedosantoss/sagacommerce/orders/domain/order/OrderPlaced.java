package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;
import java.util.Objects;

/** Domain event: an order was accepted. Published as {@code orders.created} v1. */
public record OrderPlaced(
        OrderId orderId,
        CustomerId customerId,
        ProductId productId,
        Quantity quantity,
        PaymentType paymentType,
        Instant occurredAt)
        implements OrderDomainEvent {

    public OrderPlaced {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(quantity, "quantity");
        Objects.requireNonNull(paymentType, "paymentType");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
