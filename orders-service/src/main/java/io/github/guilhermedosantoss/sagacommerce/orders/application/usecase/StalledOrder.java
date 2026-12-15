package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.time.Instant;
import java.util.Objects;

/**
 * A non-terminal order that stopped progressing, with what it is still waiting for. Purely diagnostic: nothing is
 * decided from it automatically, because a late event can still complete the saga (ADR-014 §5-6).
 *
 * @param paymentRecorded whether a payment outcome is already on the order (only for {@code CANCELLATION_PENDING})
 */
public record StalledOrder(OrderId orderId, OrderStatus status, boolean paymentRecorded, Instant updatedAt) {

    public StalledOrder {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** The durable evidence the order is missing, in the saga's terms. */
    public String waitingFor() {
        return switch (status) {
            case PENDING -> "the reservation decision (inventory.*) or the payment outcome (payments.*)";
            case CANCELLATION_PENDING -> "inventory.released: the payment was denied and the stock is not released yet";
            case CONFIRMED, CANCELLED -> "nothing (terminal)";
        };
    }
}
