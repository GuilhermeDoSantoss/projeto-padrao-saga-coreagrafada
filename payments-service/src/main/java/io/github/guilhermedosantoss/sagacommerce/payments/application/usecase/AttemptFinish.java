package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

/** How an attempt ended in the database. */
public enum AttemptFinish {
    AUTHORIZED,
    DENIED,
    UNKNOWN,
    /** Another worker took the payment over (lease expired); this result was discarded. */
    FENCED,
    /**
     * Discarded like {@link #FENCED}, but the stale attempt reported a decision that contradicts the payment's final
     * one. It cannot change the payment; the worker reports it as a saga anomaly for investigation.
     */
    CONTRADICTED,
    /** The lease ran out before the provider was called; the call was skipped and another worker reconciles. */
    LEASE_EXPIRED
}
