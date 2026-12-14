package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import java.time.Clock;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code payments.denied} → the only compensation of v1 (blueprint §14): {@code RESERVED → RELEASED},
 * {@code reserved -= q}, {@code available += q} and {@code inventory.released}, exactly once (INV-04). A
 * confirmed reservation is never released ({@code ANOMALY}, INV-02); a missing reservation is never treated
 * as permission to compensate.
 */
public class ReleaseStockReservationUseCase {

    private final ReservationTransitions transitions;
    private final InventoryEventOutbox outbox;

    public ReleaseStockReservationUseCase(
            ProcessedEvents inbox,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            InventoryEventOutbox outbox,
            Clock clock) {
        this.transitions = new ReservationTransitions(inbox, stockLevels, reservations, clock);
        this.outbox = Objects.requireNonNull(outbox, "outbox");
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException if the event was already processed
     * @throws ReservationNotFoundException if the order has no decision (semantic error)
     * @throws ReservationMismatchException if the event names another reservation (semantic error)
     */
    @Transactional
    public ReservationOutcome execute(ReservationEventCommand command) {
        return transitions.apply(command, (reservation, balances, now) -> {
            TransitionResult result = reservation.release(now);
            if (result == TransitionResult.APPLIED) {
                balances.release(reservation.quantity(), now);
                outbox.stockReleased(reservation, command.receipt(), command.paymentId());
            }
            return result;
        });
    }
}
