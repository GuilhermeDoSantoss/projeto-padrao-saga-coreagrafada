package io.github.guilhermedosantoss.sagacommerce.messaging.envelope;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Common envelope of every integration event (docs/events/event-catalog.md §2, ADR-013).
 *
 * @param eventId identity of this occurrence; equals the outbox row id, stable across re-publications
 * @param eventType topic name of the event, e.g. {@code orders.created}
 * @param schemaVersion major version of the payload contract (≥ 1)
 * @param producer service that emitted the event
 * @param aggregateType producer aggregate that changed, e.g. {@code Order}
 * @param aggregateId identity of that aggregate
 * @param correlationId identity of the business flow (saga); equals the order id in v1
 * @param causationId event that caused this one; {@code null} when caused by an HTTP request
 * @param occurredAt instant of the fact on the producer clock (UTC)
 * @param payload event-specific payload, serialized as a JSON object
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String producer,
        String aggregateType,
        UUID aggregateId,
        UUID correlationId,
        UUID causationId,
        Instant occurredAt,
        T payload) {

    private static final Pattern EVENT_TYPE = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");

    public EventEnvelope {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(producer, "producer");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(payload, "payload");
        if (!EVENT_TYPE.matcher(eventType).matches()) {
            throw new IllegalArgumentException("invalid eventType: " + eventType);
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
    }
}
