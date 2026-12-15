package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.util.Objects;
import java.util.UUID;

/**
 * Identity of a consumed integration event.
 *
 * @param consumer consumer name = Kafka consumer group ({@code payments-service.<topic>}, ADR-006)
 */
public record EventReceipt(String consumer, UUID eventId, String eventType, UUID correlationId) {

    public EventReceipt {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(correlationId, "correlationId");
    }
}
