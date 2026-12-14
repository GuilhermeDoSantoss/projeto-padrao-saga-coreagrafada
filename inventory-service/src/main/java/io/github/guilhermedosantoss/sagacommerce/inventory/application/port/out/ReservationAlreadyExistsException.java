package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;

/**
 * {@code UNIQUE(stock_reservations.order_id)} rejected a second decision for the order (INV-03). It only
 * happens when another transaction decided concurrently; the transaction rolls back and the retry finds the
 * committed decision and ends as {@code NO_OP}.
 */
public final class ReservationAlreadyExistsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReservationAlreadyExistsException(OrderId orderId, Throwable cause) {
        super("order " + orderId + " already has a reservation decision", cause);
    }
}
