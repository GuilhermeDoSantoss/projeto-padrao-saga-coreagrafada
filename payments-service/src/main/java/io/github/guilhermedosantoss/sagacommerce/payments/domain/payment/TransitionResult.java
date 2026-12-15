package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/** Outcome of applying a provider decision or an event to a payment. */
public enum TransitionResult {
    /** The state changed. */
    APPLIED,
    /** The payment already reflected the fact; nothing changed. */
    NO_OP
}
