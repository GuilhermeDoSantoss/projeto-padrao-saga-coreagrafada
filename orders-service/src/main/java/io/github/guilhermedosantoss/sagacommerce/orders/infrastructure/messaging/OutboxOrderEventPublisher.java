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
    static final int ORDERS_CREATED_VERSION = 1;

    private final OutboxWriter writer;
    private final EnvelopeSerializer serializer;
    private final UuidV7Generator eventIds;

    public OutboxOrderEventPublisher(OutboxWriter writer, EnvelopeSerializer serializer, UuidV7Generator eventIds) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.eventIds = Objects.requireNonNull(eventIds, "eventIds");
    }

    @Override
    public void record(OrderDomainEvent event) {
        switch (event) {
            case OrderPlaced placed -> recordOrderPlaced(placed);
            case OrderConfirmed confirmed ->
                throw new UnsupportedOperationException(
                        "orders.confirmed is published from Phase 4; order " + confirmed.orderId());
        }
    }

    private void recordOrderPlaced(OrderPlaced placed) {
        UUID orderId = placed.orderId().value();
        UUID eventId = eventIds.next();
        var envelope = new EventEnvelope<>(
                eventId,
                ORDERS_CREATED,
                ORDERS_CREATED_VERSION,
                PRODUCER,
                AGGREGATE_TYPE,
                orderId,
                orderId,
                null,
                placed.occurredAt(),
                new OrdersCreatedPayload(
                        orderId,
                        placed.customerId().value(),
                        placed.productId().value(),
                        placed.quantity().value(),
                        placed.paymentType().name()));
        // traceparent/tracestate stay null until OpenTelemetry is wired in Phase 6
        writer.append(new OutboxMessage(
                eventId,
                AGGREGATE_TYPE,
                orderId,
                ORDERS_CREATED,
                ORDERS_CREATED,
                orderId.toString(),
                ORDERS_CREATED_VERSION,
                serializer.toJson(envelope),
                orderId,
                null,
                null,
                null));
    }
}
