package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EventEnvelope;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.BeginOrderCancellationUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.CancelOrderOnRejectedReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.CancelOrderOnRejectedReservationUseCase.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.CompleteOrderCancellationUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.ConfirmOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.SagaEventOutcome;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Money;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.TransitionResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Thin Kafka adapters of the four saga outcomes Orders reacts to (blueprint §13): parse and validate the
 * envelope (contract errors become {@link InvalidEventException}), map it to the use case, which runs the whole
 * local transaction. No business rule lives here (ADR-002).
 *
 * <p>Each subscription has its own consumer group {@code orders-service.<topic>}, which is also the inbox
 * consumer name (ADR-006). The offset is committed only after the listener returned, i.e. after the local
 * transaction committed (AckMode RECORD). A duplicate rolled back by the inbox is acknowledged as a no-op; any
 * other failure goes to the error handler (retry or dead-letter topic, blueprint §15).
 *
 * <p>Observability (ADR-010): each use case runs in a {@code saga.step} span, child of the Kafka consumer span, and
 * a transition that ends the saga records {@code saga.duration{outcome}} from the order's durable timestamps.
 */
@Component
class OrderEventListeners {

    static final String SERVICE = "orders-service";
    static final String INSUFFICIENT_STOCK = "inventory.insufficient-stock";
    static final String STOCK_RELEASED = "inventory.released";
    static final String PAYMENT_AUTHORIZED = "payments.authorized";
    static final String PAYMENT_DENIED = "payments.denied";
    static final String INSUFFICIENT_STOCK_CONSUMER = SERVICE + "." + INSUFFICIENT_STOCK;
    static final String STOCK_RELEASED_CONSUMER = SERVICE + "." + STOCK_RELEASED;
    static final String PAYMENT_AUTHORIZED_CONSUMER = SERVICE + "." + PAYMENT_AUTHORIZED;
    static final String PAYMENT_DENIED_CONSUMER = SERVICE + "." + PAYMENT_DENIED;

    private static final String INVENTORY = "inventory-service";
    private static final String PAYMENTS = "payments-service";
    private static final Logger log = LoggerFactory.getLogger(OrderEventListeners.class);
    private static final Set<Integer> SUPPORTED_VERSIONS = Set.of(1);

    private final EnvelopeReader reader;
    private final CancelOrderOnRejectedReservationUseCase cancelOnRejection;
    private final CompleteOrderCancellationUseCase completeCancellation;
    private final ConfirmOrderUseCase confirmOrder;
    private final BeginOrderCancellationUseCase beginCancellation;
    private final MeterRegistry meters;
    private final SagaStepObserver steps;

    OrderEventListeners(
            EnvelopeReader reader,
            CancelOrderOnRejectedReservationUseCase cancelOnRejection,
            CompleteOrderCancellationUseCase completeCancellation,
            ConfirmOrderUseCase confirmOrder,
            BeginOrderCancellationUseCase beginCancellation,
            MeterRegistry meters,
            SagaStepObserver steps) {
        this.steps = steps;
        this.reader = reader;
        this.cancelOnRejection = cancelOnRejection;
        this.completeCancellation = completeCancellation;
        this.confirmOrder = confirmOrder;
        this.beginCancellation = beginCancellation;
        this.meters = meters;
    }

    @KafkaListener(id = INSUFFICIENT_STOCK_CONSUMER, groupId = INSUFFICIENT_STOCK_CONSUMER, topics = INSUFFICIENT_STOCK)
    void onInsufficientStock(ConsumerRecord<String, String> record) {
        var envelope = reader.read(
                record.value(), INSUFFICIENT_STOCK, SUPPORTED_VERSIONS, IncomingPayloads.InsufficientStock.class);
        var payload = envelope.payload();
        payload.validate();
        EventReceipt receipt = receipt(INSUFFICIENT_STOCK_CONSUMER, envelope, record, payload.orderId(), INVENTORY);
        consume(
                "order.cancel-on-rejection",
                receipt,
                () -> cancelOnRejection.execute(
                        receipt, new OrderId(payload.orderId()), RejectionReason.valueOf(payload.reason())));
    }

    @KafkaListener(id = STOCK_RELEASED_CONSUMER, groupId = STOCK_RELEASED_CONSUMER, topics = STOCK_RELEASED)
    void onStockReleased(ConsumerRecord<String, String> record) {
        var envelope =
                reader.read(record.value(), STOCK_RELEASED, SUPPORTED_VERSIONS, IncomingPayloads.StockReleased.class);
        var payload = envelope.payload();
        payload.validate();
        EventReceipt receipt = receipt(STOCK_RELEASED_CONSUMER, envelope, record, payload.orderId(), INVENTORY);
        consume(
                "order.complete-cancellation",
                receipt,
                () -> completeCancellation.execute(
                        receipt,
                        new OrderId(payload.orderId()),
                        new PaymentId(payload.paymentId()),
                        new ReservationId(payload.reservationId()),
                        envelope.occurredAt()));
    }

    @KafkaListener(id = PAYMENT_AUTHORIZED_CONSUMER, groupId = PAYMENT_AUTHORIZED_CONSUMER, topics = PAYMENT_AUTHORIZED)
    void onPaymentAuthorized(ConsumerRecord<String, String> record) {
        var envelope = reader.read(
                record.value(), PAYMENT_AUTHORIZED, SUPPORTED_VERSIONS, IncomingPayloads.PaymentAuthorized.class);
        var payload = envelope.payload();
        payload.validate();
        EventReceipt receipt = receipt(PAYMENT_AUTHORIZED_CONSUMER, envelope, record, payload.orderId(), PAYMENTS);
        consume(
                "order.confirm",
                receipt,
                () -> confirmOrder.execute(
                        receipt,
                        new OrderId(payload.orderId()),
                        new PaymentId(payload.paymentId()),
                        new ReservationId(payload.reservationId()),
                        Money.of(payload.amountCents(), payload.currency())));
    }

    @KafkaListener(id = PAYMENT_DENIED_CONSUMER, groupId = PAYMENT_DENIED_CONSUMER, topics = PAYMENT_DENIED)
    void onPaymentDenied(ConsumerRecord<String, String> record) {
        var envelope =
                reader.read(record.value(), PAYMENT_DENIED, SUPPORTED_VERSIONS, IncomingPayloads.PaymentDenied.class);
        var payload = envelope.payload();
        payload.validate();
        EventReceipt receipt = receipt(PAYMENT_DENIED_CONSUMER, envelope, record, payload.orderId(), PAYMENTS);
        consume(
                "order.begin-cancellation",
                receipt,
                () -> beginCancellation.execute(
                        receipt,
                        new OrderId(payload.orderId()),
                        new PaymentId(payload.paymentId()),
                        new ReservationId(payload.reservationId())));
    }

    private void consume(String step, EventReceipt receipt, Supplier<SagaEventOutcome> useCase) {
        SagaEventOutcome outcome = steps.observe(
                step,
                Map.of(
                        "saga.order.id", receipt.correlationId().toString(),
                        "messaging.message.id", receipt.eventId().toString(),
                        "saga.consumer", receipt.consumer()),
                () -> {
                    try {
                        return useCase.get();
                    } catch (DuplicateEventException duplicate) {
                        return null;
                    }
                },
                result -> result == null ? "DUPLICATE" : result.result().name());
        if (outcome == null) {
            meters.counter("inbox.duplicates", "consumer", receipt.consumer()).increment();
            log.debug("Duplicate {} {} ignored by the inbox", receipt.eventType(), receipt.eventId());
            return;
        }
        outcome.completion().ifPresent(completion -> Timer.builder("saga.duration")
                .description("Order saga duration, from the persisted order to its terminal state")
                .tag("outcome", completion.outcome())
                .publishPercentileHistogram()
                .register(meters)
                .record(completion.duration()));
        if (outcome.result() == TransitionResult.ANOMALY) {
            meters.counter("saga.anomalies", "consumer", receipt.consumer()).increment();
            log.error(
                    "Saga anomaly: {} {} contradicts order {} in state {}; state unchanged",
                    receipt.eventType(),
                    receipt.eventId(),
                    outcome.orderId(),
                    outcome.status());
        } else {
            log.info(
                    "{} {} -> {} order {} {}",
                    receipt.eventType(),
                    receipt.eventId(),
                    outcome.result(),
                    outcome.orderId(),
                    outcome.status());
        }
    }

    /**
     * Envelope rules shared by every subscription: the expected producer, a causation (every event Orders
     * consumes is caused by another one), and the Kafka key and the correlation equal to the order id
     * (event-catalog §1 and §2, v1 has one saga per order).
     */
    private static EventReceipt receipt(
            String consumer,
            EventEnvelope<?> envelope,
            ConsumerRecord<String, String> record,
            UUID orderId,
            String producer) {
        if (!producer.equals(envelope.producer())) {
            throw new InvalidEventException(envelope.eventType() + " must be produced by " + producer);
        }
        if (envelope.causationId() == null) {
            throw new InvalidEventException(envelope.eventType() + " requires a causationId");
        }
        if (!orderId.equals(envelope.correlationId())) {
            throw new InvalidEventException("correlationId of " + envelope.eventId() + " differs from orderId");
        }
        if (!Objects.equals(record.key(), orderId.toString())) {
            throw new InvalidEventException("record key of " + envelope.eventId() + " differs from orderId");
        }
        return new EventReceipt(consumer, envelope.eventId(), envelope.eventType(), envelope.correlationId());
    }
}
