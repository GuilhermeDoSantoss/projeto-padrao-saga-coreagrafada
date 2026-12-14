package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;

/**
 * No reservation decision exists for the order. For a consumed event this is a semantic error that goes to
 * the dead-letter topic: it never authorizes a compensation (blueprint §14, event-catalog §4.5). Over HTTP it
 * is a 404.
 */
public final class ReservationNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReservationNotFoundException(OrderId orderId) {
        super("no reservation decision for order " + orderId);
    }
}
