package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Clock;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code orders.confirmed} → {@code RESERVED → CONFIRMED}, {@code reserved -= q}, {@code sold += q}; no
 * outgoing event. A released reservation is never confirmed ({@code ANOMALY}, INV-02).
 */
public class ConfirmStockReservationUseCase {

    private final ReservationTransitions transitions;

    public ConfirmStockReservationUseCase(
            ProcessedEvents inbox,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            Clock clock) {
        this.transitions = new ReservationTransitions(inbox, stockLevels, reservations, clock);
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException if the event was already processed
     * @throws ReservationNotFoundException if the order has no decision (semantic error)
     * @throws ReservationMismatchException if the event names another reservation (semantic error)
     */
    @Transactional
    public ReservationOutcome execute(ReservationEventCommand command) {
        return transitions.apply(command, this::confirm);
    }

    private TransitionResult confirm(StockReservation reservation, StockLevel balances, Instant now) {
        TransitionResult result = reservation.confirm(now);
        if (result == TransitionResult.APPLIED) {
            balances.confirm(reservation.quantity(), now);
        }
        return result;
    }
}
