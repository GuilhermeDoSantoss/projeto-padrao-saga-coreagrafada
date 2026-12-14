package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer;

/**
 * Consumer error categories of blueprint §15.1 (ADR-014). Only {@link #TECHNICAL} errors are retried; the
 * category travels with a dead-lettered record in the {@value DeadLetterErrorHandlers#ERROR_CATEGORY_HEADER}
 * header.
 */
public enum ErrorCategory {
    /** Recoverable infrastructure failure (database down, lock timeout, deadlock): blocking retry, then DLT. */
    TECHNICAL,
    /** The record breaks the event contract: immediate DLT. */
    CONTRACT,
    /** The record is valid but refers to something that cannot exist (e.g. unknown reservation): immediate DLT. */
    SEMANTIC
}
