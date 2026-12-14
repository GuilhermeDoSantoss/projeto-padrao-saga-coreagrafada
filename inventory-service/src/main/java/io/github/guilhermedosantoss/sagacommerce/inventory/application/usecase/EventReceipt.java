package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.util.Objects;
import java.util.UUID;

/**
 * Identity of a consumed integration event, as far as the application needs it.
 *
 * @param consumer consumer name, equal to the Kafka consumer group {@code <service>.<topic>} (ADR-006)
 * @param eventId deduplication key of the inbox
 * @param eventType topic of the event
 * @param correlationId saga identity, propagated to the events this one causes
 */
public record EventReceipt(String consumer, UUID eventId, String eventType, UUID correlationId) {

    public EventReceipt {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
    }
}
