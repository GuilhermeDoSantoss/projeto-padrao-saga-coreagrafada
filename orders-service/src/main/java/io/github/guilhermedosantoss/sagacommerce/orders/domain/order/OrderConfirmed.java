package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;
import java.util.Objects;

/** Domain event: the payment was authorized and the order confirmed. Published as {@code orders.confirmed} (Phase 4). */
public record OrderConfirmed(OrderId orderId, PaymentId paymentId, Money totalAmount, Instant occurredAt)
        implements OrderDomainEvent {

    public OrderConfirmed {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(totalAmount, "totalAmount");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
