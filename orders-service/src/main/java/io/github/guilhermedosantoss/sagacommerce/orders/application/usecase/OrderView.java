package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderSnapshot;
import java.time.Instant;
import java.util.UUID;

/** Read model of one order for the query API; optional fields are {@code null} when not applicable. */
public record OrderView(
        UUID orderId,
        String customerId,
        UUID productId,
        int quantity,
        String paymentType,
        String status,
        String cancellationReason,
        Long totalAmountCents,
        String currency,
        Instant createdAt,
        Instant updatedAt) {

    static OrderView of(Order order) {
        OrderSnapshot s = order.snapshot();
        return new OrderView(
                s.id().value(),
                s.customerId().value(),
                s.productId().value(),
                s.quantity().value(),
                s.paymentType().name(),
                s.status().name(),
                s.cancellationReason() == null ? null : s.cancellationReason().name(),
                s.totalAmount() == null ? null : s.totalAmount().amountCents(),
                s.totalAmount() == null ? null : s.totalAmount().currency().getCurrencyCode(),
                s.createdAt(),
                s.updatedAt());
    }
}
