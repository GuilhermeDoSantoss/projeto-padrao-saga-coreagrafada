package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Lifecycle of an order (docs/architecture/state-machines.md §1, ADR-008). */
public enum OrderStatus {
    /** Accepted and persisted; the saga is running. */
    PENDING,
    /** Payment denied; waiting for durable evidence that the stock was released. */
    CANCELLATION_PENDING,
    /** Terminal: payment authorized. */
    CONFIRMED,
    /** Terminal: reservation rejected, or payment denied and stock released. */
    CANCELLED;

    public boolean isTerminal() {
        return this == CONFIRMED || this == CANCELLED;
    }
}
