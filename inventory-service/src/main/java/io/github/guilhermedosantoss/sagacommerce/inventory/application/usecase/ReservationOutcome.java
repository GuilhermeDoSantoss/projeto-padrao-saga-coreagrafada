package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationStatus;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import java.util.UUID;

/**
 * What a consumed event did, for logging and metrics at the edge.
 *
 * @param result {@code APPLIED}, {@code NO_OP} or {@code ANOMALY}
 * @param reservationId the decision involved
 * @param status the decision's state after the event
 */
public record ReservationOutcome(TransitionResult result, UUID reservationId, ReservationStatus status) {

    static ReservationOutcome of(TransitionResult result, StockReservation reservation) {
        return new ReservationOutcome(result, reservation.id().value(), reservation.status());
    }
}
