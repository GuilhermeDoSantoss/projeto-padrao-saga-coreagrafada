package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

/** Outcome of applying a saga event to a reservation (state-machines.md §5). */
public enum TransitionResult {
    /** The state changed. */
    APPLIED,
    /** The reservation already reflected the fact (repeated event); nothing changed. */
    NO_OP,
    /** The event contradicts the state (e.g. release of a confirmed reservation); rejected without effect. */
    ANOMALY
}
