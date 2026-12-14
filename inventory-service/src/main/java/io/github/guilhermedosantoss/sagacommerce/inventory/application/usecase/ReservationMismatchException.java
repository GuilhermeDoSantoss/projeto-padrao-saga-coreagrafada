package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;

/**
 * The event does not match the decision of its order (another reservation id, or another amount): semantic error,
 * dead-lettered. Inconsistent evidence never authorizes a compensation.
 */
public final class ReservationMismatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReservationMismatchException(OrderId orderId, ReservationId expected, ReservationId received) {
        super("order " + orderId + " has reservation " + expected + ", event refers to " + received);
    }

    public ReservationMismatchException(OrderId orderId, Money reserved, Money received) {
        super("order " + orderId + " reserved " + reserved.amountCents() + " " + reserved.currency()
                + ", event refers to " + received.amountCents() + " " + received.currency());
    }
}
