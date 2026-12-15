package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EventEnvelope;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import java.util.Objects;
import java.util.UUID;

/**
 * Appends {@code payments.authorized} / {@code payments.denied} to the outbox in the transaction that stored the
 * decision (ADR-005). Key and correlation = orderId; causation = the {@code inventory.reserved} that requested the
 * payment; aggregate = Payment.
 */
public final class OutboxPaymentEventPublisher implements PaymentEventOutbox {

    static final String PRODUCER = "payments-service";
    static final String AGGREGATE_TYPE = "Payment";
    static final String AUTHORIZED = "payments.authorized";
    static final String DENIED = "payments.denied";
    static final int VERSION = 1;

    private final OutboxWriter writer;
    private final EnvelopeSerializer serializer;
    private final IdGenerator eventIds;

    public OutboxPaymentEventPublisher(OutboxWriter writer, EnvelopeSerializer serializer, IdGenerator eventIds) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.eventIds = Objects.requireNonNull(eventIds, "eventIds");
    }

    @Override
    public void authorized(Payment payment) {
        append(
                AUTHORIZED,
                payment,
                new OutgoingPayloads.PaymentsAuthorized(
                        payment.orderId().value(),
                        payment.id().value(),
                        payment.reservationId().value(),
                        payment.amount().amountCents(),
                        payment.amount().currency().getCurrencyCode(),
                        payment.paymentType().name()));
    }

    @Override
    public void denied(Payment payment) {
        append(
                DENIED,
                payment,
                new OutgoingPayloads.PaymentsDenied(
                        payment.orderId().value(),
                        payment.id().value(),
                        payment.reservationId().value(),
                        payment.amount().amountCents(),
                        payment.amount().currency().getCurrencyCode(),
                        payment.denialReason().name()));
    }

    private void append(String eventType, Payment payment, Object payload) {
        UUID eventId = eventIds.next();
        UUID orderId = payment.orderId().value();
        UUID paymentId = payment.id().value();
        var envelope = new EventEnvelope<>(
                eventId,
                eventType,
                VERSION,
                PRODUCER,
                AGGREGATE_TYPE,
                paymentId,
                orderId,
                payment.requestEventId(),
                payment.finalizedAt(),
                payload);
        // null trace context: OutboxWriter stores the active span's W3C context (ADR-010)
        writer.append(new OutboxMessage(
                eventId,
                AGGREGATE_TYPE,
                paymentId,
                eventType,
                eventType,
                orderId.toString(),
                VERSION,
                serializer.toJson(envelope),
                orderId,
                payment.requestEventId(),
                null,
                null));
    }
}
