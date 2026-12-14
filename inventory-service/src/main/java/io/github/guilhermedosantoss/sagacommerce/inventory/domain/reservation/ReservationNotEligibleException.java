package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

/**
 * The event targets a {@code REJECTED} decision: no stock was ever reserved, so nothing can be confirmed or
 * released. A legal saga never produces this (Payments only sees accepted reservations), so it is a semantic
 * error that goes to the dead-letter topic without retry (blueprint §15.1).
 */
public final class ReservationNotEligibleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReservationNotEligibleException(ReservationId id, String operation) {
        super("cannot " + operation + " reservation " + id + ": it was rejected");
    }
}
