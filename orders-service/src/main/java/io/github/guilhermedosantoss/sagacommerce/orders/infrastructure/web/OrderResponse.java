package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.OrderView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Current state of an order; optional fields are omitted while not applicable. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Persisted order state; may be intermediate (PENDING, CANCELLATION_PENDING) while the saga runs")
record OrderResponse(
        UUID orderId,
        String customerId,
        UUID productId,
        int quantity,
        String paymentType,

        @Schema(allowableValues = {"PENDING", "CANCELLATION_PENDING", "CONFIRMED", "CANCELLED"})
        String status,

        @Schema(allowableValues = {"INSUFFICIENT_STOCK", "PRODUCT_UNAVAILABLE", "PAYMENT_DENIED"})
        String cancellationReason,

        Long totalAmountCents,
        String currency,
        Instant createdAt,
        Instant updatedAt) {

    static OrderResponse of(OrderView view) {
        return new OrderResponse(
                view.orderId(),
                view.customerId(),
                view.productId(),
                view.quantity(),
                view.paymentType(),
                view.status(),
                view.cancellationReason(),
                view.totalAmountCents(),
                view.currency(),
                view.createdAt(),
                view.updatedAt());
    }
}
