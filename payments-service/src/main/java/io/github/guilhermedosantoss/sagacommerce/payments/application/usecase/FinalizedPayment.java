package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Instant;

/** A payment with a final decision, as stored locally. */
public record FinalizedPayment(
        PaymentId paymentId,
        PaymentStatus status,
        String providerIdempotencyKey,
        Instant finalizedAt,
        long amountCents) {}
