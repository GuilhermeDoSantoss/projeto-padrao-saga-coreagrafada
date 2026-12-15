package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import java.util.UUID;

/** Payloads of the events Payments produces (event-catalog §4.4 and §4.5; {@code contracts/events/payments.*}). */
final class OutgoingPayloads {

    private OutgoingPayloads() {}

    record PaymentsAuthorized(
            UUID orderId, UUID paymentId, UUID reservationId, long amountCents, String currency, String paymentType) {}

    record PaymentsDenied(
            UUID orderId, UUID paymentId, UUID reservationId, long amountCents, String currency, String reason) {}
}
