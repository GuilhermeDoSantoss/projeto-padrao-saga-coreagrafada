package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EventEnvelope;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderConfirmed;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderDomainEvent;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderPlaced;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Translates Orders domain events into integration events and appends them to the outbox, inside
 * the caller's transaction. The relay publishes them later (ADR-005).
 */
public final class OutboxOrderEventPublisher implements OrderEventOutbox {

    static final String PRODUCER = "orders-service";
    static final String AGGREGATE_TYPE = "Order";
    static final String ORDERS_CREATED = "orders.created";
    static final String ORDERS_CONFIRMED = "orders.confirmed";
    static final int SCHEMA_VERSION = 1;

    private final OutboxWriter writer;
    private final EnvelopeSerializer serializer;
    private final UuidV7Generator eventIds;

    public OutboxOrderEventPublisher(OutboxWriter writer, EnvelopeSerializer serializer, UuidV7Generator eventIds) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.eventIds = Objects.requireNonNull(eventIds, "eventIds");
    }

    @Override
    public void record(OrderDomainEvent event, UUID causationId) {
        switch (event) {
            case OrderPlaced placed ->
                append(
                        ORDERS_CREATED,
                        placed.orderId().value(),
                        causationId,
                        placed.occurredAt(),
                        new OrdersCreatedPayload(
                                placed.orderId().value(),
                                placed.customerId().value(),
                                placed.productId().value(),
                                placed.quantity().value(),
                                placed.paymentType().name()));
            case OrderConfirmed confirmed -> {
                // the confirmation is always caused by payments.authorized (event-catalog §4.2)
                Objects.requireNonNull(causationId, "orders.confirmed requires the causing payments.authorized");
                append(
                        ORDERS_CONFIRMED,
                        confirmed.orderId().value(),
                        causationId,
                        confirmed.occurredAt(),
                        new OrdersConfirmedPayload(
                                confirmed.orderId().value(),
                                confirmed.reservationId().value(),
                                confirmed.paymentId().value()));
            }
        }
    }

    /** One saga per order in v1: the aggregate, the correlation and the Kafka key are all the order id. */
    private void append(String topic, UUID orderId, UUID causationId, Instant occurredAt, Object payload) {
        UUID eventId = eventIds.next();
        var envelope = new EventEnvelope<>(
                eventId,
                topic,
                SCHEMA_VERSION,
                PRODUCER,
                AGGREGATE_TYPE,
                orderId,
                orderId,
                causationId,
                occurredAt,
                payload);
        // null trace context: OutboxWriter stores the active span's W3C context (ADR-010)
        writer.append(new OutboxMessage(
                eventId,
                AGGREGATE_TYPE,
                orderId,
                topic,
                topic,
                orderId.toString(),
                SCHEMA_VERSION,
                serializer.toJson(envelope),
                orderId,
                causationId,
                null,
                null));
    }
}
