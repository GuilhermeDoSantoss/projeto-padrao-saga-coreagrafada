package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Definitive payment result observed by Orders; technical failures never become {@link #DENIED}. */
public enum PaymentOutcome {
    AUTHORIZED,
    DENIED
}
