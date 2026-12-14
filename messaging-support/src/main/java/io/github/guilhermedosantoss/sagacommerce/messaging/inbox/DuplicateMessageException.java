package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

import java.util.UUID;

/**
 * The event was already processed by this consumer (primary-key violation on {@code processed_messages}).
 * Thrown on purpose so the consumer transaction rolls back; the caller treats it as a successful no-op and
 * lets the offset be committed (ADR-006, blueprint §12.2).
 */
public final class DuplicateMessageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String consumerName;
    private final UUID eventId;

    public DuplicateMessageException(String consumerName, UUID eventId, Throwable cause) {
        super("event " + eventId + " already processed by " + consumerName, cause);
        this.consumerName = consumerName;
        this.eventId = eventId;
    }

    public String consumerName() {
        return consumerName;
    }

    public UUID eventId() {
        return eventId;
    }
}
