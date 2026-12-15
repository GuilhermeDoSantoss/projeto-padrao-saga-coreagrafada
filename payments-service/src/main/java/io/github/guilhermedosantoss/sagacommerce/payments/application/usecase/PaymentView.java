package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Operational read of a payment and its attempts; optional fields are {@code null} when not applicable. */
public record PaymentView(
        UUID paymentId,
        UUID orderId,
        UUID reservationId,
        long amountCents,
        String currency,
        String paymentType,
        String status,
        String denialReason,
        int attemptCount,
        boolean requiresManualReview,
        String lastError,
        Instant createdAt,
        Instant updatedAt,
        Instant finalizedAt,
        List<Attempt> attempts) {

    public PaymentView {
        attempts = List.copyOf(attempts);
    }

    public record Attempt(
            int attemptNumber,
            String operation,
            String result,
            String errorDetail,
            Instant startedAt,
            Instant finishedAt) {}
}
