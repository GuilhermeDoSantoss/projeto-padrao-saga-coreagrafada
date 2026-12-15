package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EventEnvelope;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Translates reservation decisions into integration events and appends them to the outbox inside the
 * consumer transaction; the relay publishes them later (ADR-005). Every event is keyed by {@code orderId},
 * carries the saga's {@code correlationId} and names the consumed event as {@code causationId}.
 */
public final class OutboxInventoryEventPublisher implements InventoryEventOutbox {

    static final String PRODUCER = "inventory-service";
    static final String AGGREGATE_TYPE = "StockReservation";
    static final String INVENTORY_RESERVED = "inventory.reserved";
    static final String INVENTORY_INSUFFICIENT_STOCK = "inventory.insufficient-stock";
    static final String INVENTORY_RELEASED = "inventory.released";
    static final String RELEASE_REASON_PAYMENT_DENIED = "PAYMENT_DENIED";
    static final int VERSION = 1;

    private final OutboxWriter writer;
    private final EnvelopeSerializer serializer;
    private final IdGenerator eventIds;

    public OutboxInventoryEventPublisher(OutboxWriter writer, EnvelopeSerializer serializer, IdGenerator eventIds) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.eventIds = Objects.requireNonNull(eventIds, "eventIds");
    }

    @Override
    public void stockReserved(StockReservation reservation, EventReceipt cause, String customerId, String paymentType) {
        append(
                INVENTORY_RESERVED,
                reservation,
                cause,
                reservation.createdAt(),
                new OutgoingPayloads.InventoryReserved(
                        reservation.orderId().value(),
                        reservation.id().value(),
                        reservation.productId().value(),
                        reservation.quantity(),
                        reservation.unitPrice().amountCents(),
                        reservation.totalAmount().amountCents(),
                        reservation.unitPrice().currency().getCurrencyCode(),
                        customerId,
                        paymentType));
    }

    @Override
    public void reservationRejected(StockReservation reservation, EventReceipt cause) {
        append(
                INVENTORY_INSUFFICIENT_STOCK,
                reservation,
                cause,
                reservation.createdAt(),
                new OutgoingPayloads.InventoryInsufficientStock(
                        reservation.orderId().value(),
                        reservation.id().value(),
                        reservation.productId().value(),
                        reservation.quantity(),
                        reservation.rejectionReason().name()));
    }

    @Override
    public void stockReleased(StockReservation reservation, EventReceipt cause, UUID paymentId) {
        append(
                INVENTORY_RELEASED,
                reservation,
                cause,
                reservation.releasedAt(),
                new OutgoingPayloads.InventoryReleased(
                        reservation.orderId().value(),
                        reservation.id().value(),
                        reservation.productId().value(),
                        reservation.quantity(),
                        RELEASE_REASON_PAYMENT_DENIED,
                        paymentId));
    }

    private void append(
            String eventType, StockReservation reservation, EventReceipt cause, Instant occurredAt, Object payload) {
        UUID eventId = eventIds.next();
        UUID orderId = reservation.orderId().value();
        UUID reservationId = reservation.id().value();
        var envelope = new EventEnvelope<>(
                eventId,
                eventType,
                VERSION,
                PRODUCER,
                AGGREGATE_TYPE,
                reservationId,
                cause.correlationId(),
                cause.eventId(),
                occurredAt,
                payload);
        // null trace context: OutboxWriter stores the active span's W3C context (ADR-010)
        writer.append(new OutboxMessage(
                eventId,
                AGGREGATE_TYPE,
                reservationId,
                eventType,
                eventType,
                orderId.toString(),
                VERSION,
                serializer.toJson(envelope),
                cause.correlationId(),
                cause.eventId(),
                null,
                null));
    }
}
