package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.util.Objects;
import java.util.UUID;

/**
 * A message to be written to the transactional outbox (ADR-005).
 *
 * @param eventId outbox row id and event identity (UUIDv7)
 * @param aggregateType producer aggregate type
 * @param aggregateId producer aggregate id; outbox ordering is preserved per aggregate id
 * @param eventType event type (topic name)
 * @param topic destination Kafka topic
 * @param messageKey Kafka record key ({@code orderId} for every saga event)
 * @param schemaVersion payload contract major version
 * @param payload serialized envelope (JSON)
 * @param correlationId saga identity
 * @param causationId causing event, or {@code null}
 * @param traceparent W3C trace context of the fact, or {@code null} to let {@link OutboxWriter} capture the active
 *     span
 * @param tracestate W3C trace state, or {@code null}
 */
public record OutboxMessage(
        UUID eventId,
        String aggregateType,
        UUID aggregateId,
        String eventType,
        String topic,
        String messageKey,
        int schemaVersion,
        String payload,
        UUID correlationId,
        UUID causationId,
        String traceparent,
        String tracestate) {

    public OutboxMessage {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(messageKey, "messageKey");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(correlationId, "correlationId");
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
    }
}
