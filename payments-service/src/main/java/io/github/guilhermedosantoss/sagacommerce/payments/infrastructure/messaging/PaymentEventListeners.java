package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestOutcome;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestPaymentCommand;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestPaymentUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Thin Kafka adapter: validates {@code inventory.reserved} (contract errors go to the DLT, no payment is started)
 * and registers the payment request. The provider is never called here: the worker does it after the commit.
 */
@Component
class PaymentEventListeners {

    static final String INVENTORY_RESERVED = "inventory.reserved";
    static final String CONSUMER = "payments-service." + INVENTORY_RESERVED;

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListeners.class);
    private static final Set<Integer> SUPPORTED_VERSIONS = Set.of(1);

    private final EnvelopeReader reader;
    private final RequestPaymentUseCase requestPayment;
    private final MeterRegistry meters;
    private final SagaStepObserver steps;

    PaymentEventListeners(
            EnvelopeReader reader, RequestPaymentUseCase requestPayment, MeterRegistry meters, SagaStepObserver steps) {
        this.steps = steps;
        this.reader = reader;
        this.requestPayment = requestPayment;
        this.meters = meters;
    }

    @KafkaListener(id = CONSUMER, groupId = CONSUMER, topics = INVENTORY_RESERVED)
    void onInventoryReserved(ConsumerRecord<String, String> record) {
        var envelope =
                reader.read(record.value(), INVENTORY_RESERVED, SUPPORTED_VERSIONS, InventoryReservedPayload.class);
        InventoryReservedPayload payload = envelope.payload();
        payload.validate();
        if (!"inventory-service".equals(envelope.producer())) {
            throw new InvalidEventException("inventory.reserved must be produced by inventory-service");
        }
        if (!payload.orderId().equals(envelope.correlationId())
                || !Objects.equals(record.key(), payload.orderId().toString())) {
            throw new InvalidEventException("key and correlationId of " + envelope.eventId() + " must equal orderId");
        }
        if (envelope.causationId() == null) {
            throw new InvalidEventException("inventory.reserved requires a causationId");
        }
        EventReceipt receipt =
                new EventReceipt(CONSUMER, envelope.eventId(), envelope.eventType(), envelope.correlationId());
        // saga.step span (ADR-010): the payment row stores this span's context for the worker
        RequestOutcome outcome = steps.observe(
                "payment.request",
                Map.of(
                        "saga.order.id", payload.orderId().toString(),
                        "messaging.message.id", envelope.eventId().toString(),
                        "saga.consumer", CONSUMER),
                () -> {
                    try {
                        return requestPayment.execute(new RequestPaymentCommand(
                                receipt,
                                new OrderId(payload.orderId()),
                                new ReservationId(payload.reservationId()),
                                new CustomerId(payload.customerId()),
                                Money.brl(payload.totalAmountCents()),
                                PaymentType.valueOf(payload.paymentType())));
                    } catch (DuplicateEventException duplicate) {
                        return null;
                    }
                },
                result -> result == null ? "DUPLICATE" : result.result(),
                result -> result == null
                        ? Map.of()
                        : Map.of("saga.payment.id", result.paymentId().toString()));
        if (outcome == null) {
            meters.counter("inbox.duplicates", "consumer", CONSUMER).increment();
            log.debug("Duplicate {} {} ignored by the inbox", INVENTORY_RESERVED, envelope.eventId());
            return;
        }
        if ("ANOMALY".equals(outcome.result())) {
            meters.counter("saga.anomalies", "consumer", CONSUMER).increment();
            log.error(
                    "Saga anomaly: {} {} asks a different payment for order {} (payment {} {}); nothing changed",
                    INVENTORY_RESERVED,
                    envelope.eventId(),
                    payload.orderId(),
                    outcome.paymentId(),
                    outcome.status());
        } else {
            log.info(
                    "{} {} -> {} payment {} {} (order {})",
                    INVENTORY_RESERVED,
                    envelope.eventId(),
                    outcome.result(),
                    outcome.paymentId(),
                    outcome.status(),
                    payload.orderId());
        }
    }
}
