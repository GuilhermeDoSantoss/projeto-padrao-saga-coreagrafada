package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.time.Instant;

/**
 * Result of accepting an order. A replay returns exactly the original acceptance ({@code PENDING}),
 * not the current state; clients poll {@code GET /api/v1/orders/{id}} for progress.
 *
 * @param replayed {@code true} when the idempotency key had already created this order
 */
public record PlaceOrderResult(OrderId orderId, OrderStatus status, Instant createdAt, boolean replayed) {}
