package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Outcome of applying a saga event to an order (state-machines.md §5). */
public enum TransitionResult {
    /** The state changed. */
    APPLIED,
    /** The order already reflected the fact (repeated or late event); nothing changed. */
    NO_OP,
    /** The event contradicts the current state; rejected without effect and reported. */
    ANOMALY
}
