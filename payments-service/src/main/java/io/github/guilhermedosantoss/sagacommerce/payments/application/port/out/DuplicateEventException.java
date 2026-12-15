package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import java.util.UUID;

/** The consumer already processed this event; the transaction rolls back and the record is acknowledged. */
public final class DuplicateEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DuplicateEventException(String consumer, UUID eventId, Throwable cause) {
        super("event " + eventId + " already processed by " + consumer, cause);
    }
}
