package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.util.Map;

/**
 * Some attempts of a worker cycle could not store their result (a database failure in {@code finish}). Carries how
 * the other attempts of the batch ended, so the worker still reports them (metrics, anomalies) instead of losing
 * them with the exception. The first failure is the cause; the others are suppressed.
 */
public final class AttemptsFailedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Map<AttemptFinish, Integer> completed;

    public AttemptsFailedException(Map<AttemptFinish, Integer> completed, RuntimeException firstFailure) {
        super("a payment attempt could not store its result; it keeps its claim until the lease expires", firstFailure);
        this.completed = Map.copyOf(completed);
    }

    /** How the attempts that did complete in the same cycle ended. */
    public Map<AttemptFinish, Integer> completed() {
        return completed;
    }
}
