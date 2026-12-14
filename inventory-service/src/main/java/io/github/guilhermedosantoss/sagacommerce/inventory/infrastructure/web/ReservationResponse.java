package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The reservation decision of an order; optional fields are omitted while not applicable. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Durable reservation decision of an order (one per order)")
record ReservationResponse(
        UUID reservationId,
        UUID orderId,
        UUID productId,
        int quantity,
        Long unitPriceCents,
        Long totalAmountCents,
        String currency,

        @Schema(allowableValues = {"RESERVED", "REJECTED", "CONFIRMED", "RELEASED"})
        String status,

        @Schema(allowableValues = {"INSUFFICIENT_STOCK", "PRODUCT_NOT_FOUND", "PRODUCT_INACTIVE"})
        String rejectionReason,

        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant releasedAt) {

    static ReservationResponse of(ReservationView view) {
        return new ReservationResponse(
                view.reservationId(),
                view.orderId(),
                view.productId(),
                view.quantity(),
                view.unitPriceCents(),
                view.totalAmountCents(),
                view.currency(),
                view.status(),
                view.rejectionReason(),
                view.createdAt(),
                view.updatedAt(),
                view.confirmedAt(),
                view.releasedAt());
    }
}
