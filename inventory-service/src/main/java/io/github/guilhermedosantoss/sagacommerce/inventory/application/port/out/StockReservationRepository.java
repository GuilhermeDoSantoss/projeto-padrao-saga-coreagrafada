package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import java.util.Optional;

/** Reservation decisions, one per order. */
public interface StockReservationRepository {

    /** @throws ReservationAlreadyExistsException if the order already has a decision */
    void add(StockReservation reservation);

    /** Plain read (no lock). */
    Optional<StockReservation> findByOrderId(OrderId orderId);

    /** Reads and locks the decision; call it only after locking the product balances (ADR-007 lock order). */
    Optional<StockReservation> lockByOrderId(OrderId orderId);

    void update(StockReservation reservation);
}
