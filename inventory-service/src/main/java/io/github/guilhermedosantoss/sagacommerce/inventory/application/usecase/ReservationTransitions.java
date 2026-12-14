package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationNotEligibleException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationStatus;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockInvariantViolationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Shared unit of work of the events that move an existing reservation (confirmation and release). Runs in
 * the caller's transaction and follows the lock order of ADR-007:
 *
 * <ol>
 *   <li>inbox insert (first statement);
 *   <li>plain read of the decision, only to learn the product and validate the event (a {@code REJECTED}
 *       decision is refused here: nothing was ever reserved);
 *   <li>lock {@code stock_levels}, then lock the reservation and re-read it, so the transition is decided
 *       on the latest committed state;
 *   <li>guarded transition; balances and reservation are written only when it is {@code APPLIED}.
 * </ol>
 */
final class ReservationTransitions {

    @FunctionalInterface
    interface Transition {
        TransitionResult apply(StockReservation reservation, StockLevel balances, Instant now);
    }

    private final ProcessedEvents inbox;
    private final StockLevelRepository stockLevels;
    private final StockReservationRepository reservations;
    private final Clock clock;

    ReservationTransitions(
            ProcessedEvents inbox,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            Clock clock) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.stockLevels = Objects.requireNonNull(stockLevels, "stockLevels");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    ReservationOutcome apply(ReservationEventCommand command, Transition transition) {
        inbox.register(command.receipt(), command.orderId());

        StockReservation snapshot = reservations
                .findByOrderId(command.orderId())
                .orElseThrow(() -> new ReservationNotFoundException(command.orderId()));
        if (!snapshot.id().equals(command.reservationId())) {
            throw new ReservationMismatchException(command.orderId(), snapshot.id(), command.reservationId());
        }
        if (snapshot.status() == ReservationStatus.REJECTED) {
            // terminal and immutable, so the unlocked read is enough; there may be no balances to lock at all
            throw new ReservationNotEligibleException(
                    snapshot.id(), command.receipt().eventType());
        }
        if (command.paymentAmount() != null && !command.paymentAmount().equals(snapshot.totalAmount())) {
            // the price snapshot is immutable as well; inconsistent evidence never authorizes a compensation
            throw new ReservationMismatchException(command.orderId(), snapshot.totalAmount(), command.paymentAmount());
        }

        StockLevel balances = stockLevels
                .lock(snapshot.productId())
                .orElseThrow(() -> new StockInvariantViolationException("reservation " + snapshot.id()
                        + " refers to product " + snapshot.productId() + " without balances"));
        StockReservation reservation = reservations
                .lockByOrderId(command.orderId())
                .orElseThrow(() -> new IllegalStateException("reservation of " + command.orderId() + " vanished"));

        TransitionResult result = transition.apply(reservation, balances, clock.instant());
        if (result == TransitionResult.APPLIED) {
            stockLevels.update(balances);
            reservations.update(reservation);
        } else {
            inbox.recordOutcome(command.receipt(), result);
        }
        return ReservationOutcome.of(result, reservation);
    }
}
