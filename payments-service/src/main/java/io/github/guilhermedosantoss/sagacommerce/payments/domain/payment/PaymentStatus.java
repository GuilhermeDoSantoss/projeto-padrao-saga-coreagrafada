package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/**
 * State of a payment (state-machines.md §3). {@link #AUTHORIZED} and {@link #DENIED} are terminal;
 * {@link #UNKNOWN} means "the provider may or may not have decided" and is never treated as a refusal (INV-09).
 */
public enum PaymentStatus {
    PENDING,
    PROCESSING,
    AUTHORIZED,
    DENIED,
    UNKNOWN;

    public boolean isFinal() {
        return this == AUTHORIZED || this == DENIED;
    }
}
