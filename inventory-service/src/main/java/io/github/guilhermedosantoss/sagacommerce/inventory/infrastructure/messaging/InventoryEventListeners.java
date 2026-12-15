package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ConfirmStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReleaseStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationEventCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationOutcome;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EventEnvelope;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
 * Thin Kafka adapters: parse and validate the envelope (contract errors become {@link InvalidEventException}),
 * map it to a command and call the use case, which runs the whole local transaction. No business rule lives
 * here (ADR-002).
 *
 * <p>Each subscription has its own consumer group {@code inventory-service.<topic>}, which is also the inbox
 * consumer name (ADR-006). The listener returns normally after the transaction committed, and only then does
 * Spring Kafka commit the offset (AckMode RECORD). A duplicate rolled back by the inbox is acknowledged as a
 * no-op; any other failure goes to the error handler (retry or dead-letter topic, blueprint §15).
 */
@Component
class InventoryEventListeners {

    static final String SERVICE = "inventory-service";
    static final String ORDERS_CREATED = "orders.created";
    static final String ORDERS_CONFIRMED = "orders.confirmed";
    static final String PAYMENTS_DENIED = "payments.denied";
    static final String ORDERS_CREATED_CONSUMER = SERVICE + "." + ORDERS_CREATED;
    static final String ORDERS_CONFIRMED_CONSUMER = SERVICE + "." + ORDERS_CONFIRMED;
    static final String PAYMENTS_DENIED_CONSUMER = SERVICE + "." + PAYMENTS_DENIED;

    private static final Logger log = LoggerFactory.getLogger(InventoryEventListeners.class);
    private static final Set<Integer> SUPPORTED_VERSIONS = Set.of(1);

    private final EnvelopeReader reader;
    private final ReserveStockUseCase reserveStock;
    private final ConfirmStockReservationUseCase confirmReservation;
    private final ReleaseStockReservationUseCase releaseReservation;
    private final MeterRegistry meters;
    private final SagaStepObserver steps;

    InventoryEventListeners(
            EnvelopeReader reader,
            ReserveStockUseCase reserveStock,
            ConfirmStockReservationUseCase confirmReservation,
            ReleaseStockReservationUseCase releaseReservation,
            MeterRegistry meters,
            SagaStepObserver steps) {
        this.steps = steps;
        this.reader = reader;
        this.reserveStock = reserveStock;
        this.confirmReservation = confirmReservation;
        this.releaseReservation = releaseReservation;
        this.meters = meters;
    }

    @KafkaListener(id = ORDERS_CREATED_CONSUMER, groupId = ORDERS_CREATED_CONSUMER, topics = ORDERS_CREATED)
    void onOrdersCreated(ConsumerRecord<String, String> record) {
        var envelope =
                reader.read(record.value(), ORDERS_CREATED, SUPPORTED_VERSIONS, IncomingPayloads.OrdersCreated.class);
        var payload = envelope.payload();
        payload.validate();
        EventReceipt receipt = receipt(ORDERS_CREATED_CONSUMER, envelope, record, payload.orderId(), "orders-service");
        consume(
                "stock.reserve",
                receipt,
                () -> reserveStock.execute(new ReserveStockCommand(
                        receipt,
                        new OrderId(payload.orderId()),
                        new ProductId(payload.productId()),
                        payload.quantity(),
                        payload.customerId(),
                        payload.paymentType())));
    }

    @KafkaListener(id = ORDERS_CONFIRMED_CONSUMER, groupId = ORDERS_CONFIRMED_CONSUMER, topics = ORDERS_CONFIRMED)
    void onOrdersConfirmed(ConsumerRecord<String, String> record) {
        var envelope = reader.read(
                record.value(), ORDERS_CONFIRMED, SUPPORTED_VERSIONS, IncomingPayloads.OrdersConfirmed.class);
        var payload = envelope.payload();
        payload.validate();
        requireCausation(envelope);
        EventReceipt receipt =
                receipt(ORDERS_CONFIRMED_CONSUMER, envelope, record, payload.orderId(), "orders-service");
        consume(
                "stock.confirm",
                receipt,
                () -> confirmReservation.execute(new ReservationEventCommand(
                        receipt,
                        new OrderId(payload.orderId()),
                        new ReservationId(payload.reservationId()),
                        payload.paymentId())));
    }

    @KafkaListener(id = PAYMENTS_DENIED_CONSUMER, groupId = PAYMENTS_DENIED_CONSUMER, topics = PAYMENTS_DENIED)
    void onPaymentsDenied(ConsumerRecord<String, String> record) {
        var envelope =
                reader.read(record.value(), PAYMENTS_DENIED, SUPPORTED_VERSIONS, IncomingPayloads.PaymentsDenied.class);
        var payload = envelope.payload();
        payload.validate();
        requireCausation(envelope);
        EventReceipt receipt =
                receipt(PAYMENTS_DENIED_CONSUMER, envelope, record, payload.orderId(), "payments-service");
        consume(
                "stock.release",
                receipt,
                () -> releaseReservation.execute(new ReservationEventCommand(
                        receipt,
                        new OrderId(payload.orderId()),
                        new ReservationId(payload.reservationId()),
                        payload.paymentId(),
                        new Money(payload.amountCents(), Money.BRL))));
    }

    /**
     * Runs the use case in a {@code saga.step} span (ADR-010); {@code stock.release} is the compensation. The outcome
     * tag is the resulting reservation state when the transition applied, otherwise {@code NO_OP}, {@code ANOMALY}
     * or {@code DUPLICATE}.
     */
    private void consume(String step, EventReceipt receipt, Supplier<ReservationOutcome> useCase) {
        ReservationOutcome outcome = steps.observe(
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
                result -> result == null
                        ? "DUPLICATE"
                        : result.result() == TransitionResult.APPLIED
                                ? result.status().name()
                                : result.result().name(),
                result -> result == null
                        ? Map.of()
                        : Map.of("saga.reservation.id", result.reservationId().toString()));
        if (outcome == null) {
            meters.counter("inbox.duplicates", "consumer", receipt.consumer()).increment();
            log.debug("Duplicate {} {} ignored by the inbox", receipt.eventType(), receipt.eventId());
            return;
        }
        if (outcome.result() == TransitionResult.ANOMALY) {
            anomalies(receipt).increment();
            log.error(
                    "Saga anomaly: {} {} contradicts reservation {} in state {}; state unchanged (order {})",
                    receipt.eventType(),
                    receipt.eventId(),
                    outcome.reservationId(),
                    outcome.status(),
                    receipt.correlationId());
        } else {
            log.info(
                    "{} {} -> {} reservation {} {} (order {})",
                    receipt.eventType(),
                    receipt.eventId(),
                    outcome.result(),
                    outcome.reservationId(),
                    outcome.status(),
                    receipt.correlationId());
        }
    }

    private Counter anomalies(EventReceipt receipt) {
        return meters.counter("saga.anomalies", "consumer", receipt.consumer());
    }

    /**
     * Envelope rules shared by every subscription: the expected producer, the Kafka key and the correlation
     * equal the order id (event-catalog §1 and §2, v1 has one saga per order).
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
        if (!orderId.equals(envelope.correlationId())) {
            throw new InvalidEventException("correlationId of " + envelope.eventId() + " differs from orderId");
        }
        if (!Objects.equals(record.key(), orderId.toString())) {
            throw new InvalidEventException("record key of " + envelope.eventId() + " differs from orderId");
        }
        return new EventReceipt(consumer, envelope.eventId(), envelope.eventType(), envelope.correlationId());
    }

    private static void requireCausation(EventEnvelope<?> envelope) {
        if (envelope.causationId() == null) {
            throw new InvalidEventException(envelope.eventType() + " requires a causationId");
        }
    }
}
