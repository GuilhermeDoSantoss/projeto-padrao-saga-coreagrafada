package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A payment and its provider attempts; optional fields are omitted while not applicable. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(
        description =
                "Payment of an order; UNKNOWN means the provider outcome is still being reconciled, never a refusal")
record PaymentResponse(
        UUID paymentId,
        UUID orderId,
        UUID reservationId,
        long amountCents,
        String currency,
        String paymentType,

        @Schema(allowableValues = {"PENDING", "PROCESSING", "AUTHORIZED", "DENIED", "UNKNOWN"})
        String status,

        @Schema(allowableValues = {"CARD_DECLINED", "AMOUNT_LIMIT_EXCEEDED"})
        String denialReason,

        int attemptCount,
        boolean requiresManualReview,
        String lastError,
        Instant createdAt,
        Instant updatedAt,
        Instant finalizedAt,
        List<PaymentView.Attempt> attempts) {

    static PaymentResponse of(PaymentView view) {
        return new PaymentResponse(
                view.paymentId(),
                view.orderId(),
                view.reservationId(),
                view.amountCents(),
                view.currency(),
                view.paymentType(),
                view.status(),
                view.denialReason(),
                view.attemptCount(),
                view.requiresManualReview(),
                view.lastError(),
                view.createdAt(),
                view.updatedAt(),
                view.finalizedAt(),
                view.attempts());
    }
}
