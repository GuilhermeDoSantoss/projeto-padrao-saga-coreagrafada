package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * Content of {@code orders.confirmed} or {@code payments.denied} that targets an existing reservation.
 *
 * @param reservationId reservation the producer refers to; must match the order's decision
 * @param paymentId payment that caused the event (evidence carried by {@code inventory.released})
 * @param paymentAmount amount the event refers to, checked against the reservation snapshot; {@code null} when
 *     the event carries none ({@code orders.confirmed})
 */
public record ReservationEventCommand(
        EventReceipt receipt, OrderId orderId, ReservationId reservationId, UUID paymentId, Money paymentAmount) {

    /** Command for an event without an amount ({@code orders.confirmed}). */
    public ReservationEventCommand(EventReceipt receipt, OrderId orderId, ReservationId reservationId, UUID paymentId) {
        this(receipt, orderId, reservationId, paymentId, null);
    }

    public ReservationEventCommand {
        Objects.requireNonNull(receipt, "receipt");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(paymentId, "paymentId");
    }
}
