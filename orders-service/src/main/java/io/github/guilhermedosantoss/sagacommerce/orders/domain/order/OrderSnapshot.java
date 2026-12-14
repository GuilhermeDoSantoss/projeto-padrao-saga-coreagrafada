package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;

/**
 * Complete persisted state of an {@link Order}, used to restore and store the aggregate without
 * exposing setters. Optional fields are {@code null} when not applicable.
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
        Money totalAmount,
        Instant stockReleasedAt,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant cancelledAt) {}
