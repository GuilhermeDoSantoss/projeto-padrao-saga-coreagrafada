package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import java.util.UUID;

/**
 * The consumer already processed this event. Raised by the inbox as the first statement of the consumer
 * transaction, which then rolls back; the caller acknowledges the record without any effect (ADR-006).
 */
public final class DuplicateEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DuplicateEventException(String consumer, UUID eventId, Throwable cause) {
        super("event " + eventId + " already processed by " + consumer, cause);
    }
}
