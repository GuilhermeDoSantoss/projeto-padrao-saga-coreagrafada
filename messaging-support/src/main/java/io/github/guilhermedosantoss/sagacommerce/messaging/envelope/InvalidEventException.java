package io.github.guilhermedosantoss.sagacommerce.messaging.envelope;

/**
 * The record violates the event contract: invalid JSON, missing or malformed field, unsupported
 * {@code schemaVersion}, unknown value in a decision field or inconsistent values (blueprint §15.1,
 * category <em>contract</em>). Never retried: the record goes to the dead-letter topic as it is.
 */
public final class InvalidEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidEventException(String message) {
        super(message);
    }

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
