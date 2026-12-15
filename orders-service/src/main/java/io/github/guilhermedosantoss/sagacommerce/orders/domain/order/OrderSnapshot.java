package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;

/**
 * Complete persisted state of an {@link Order}, used to restore and store the aggregate without
 * exposing setters. Optional fields are {@code null} when not applicable. {@code stalledSince} belongs to the
 * local reconciliation (Phase 5): transitions never change it, and storing an order must preserve it.
 */
public record OrderSnapshot(
        OrderId id,
        CustomerId customerId,
        ProductId productId,
        Quantity quantity,
        PaymentType paymentType,
        OrderStatus status,
        CancellationReason cancellationReason,
        PaymentOutcome paymentOutcome,
        PaymentId paymentId,
        ReservationId reservationId,
        Money totalAmount,
        Instant stockReleasedAt,
        Instant stalledSince,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant cancelledAt) {}
