package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CancellationReason;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.time.Clock;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code inventory.insufficient-stock} → {@code PENDING → CANCELLED}. Nothing was reserved, so no compensation
 * is needed (blueprint §13.2).
 */
public class CancelOrderOnRejectedReservationUseCase {

    /** Why Inventory rejected the reservation, as published in {@code inventory.insufficient-stock} v1. */
    public enum RejectionReason {
        INSUFFICIENT_STOCK,
        PRODUCT_NOT_FOUND,
        PRODUCT_INACTIVE;

        /** The customer sees one reason for a product that cannot be sold, whatever the catalog detail. */
        CancellationReason toCancellationReason() {
            return this == INSUFFICIENT_STOCK
                    ? CancellationReason.INSUFFICIENT_STOCK
                    : CancellationReason.PRODUCT_UNAVAILABLE;
        }
    }

    private final OrderTransitions transitions;

    public CancelOrderOnRejectedReservationUseCase(
            ProcessedEvents inbox, OrderRepository orders, OrderEventOutbox outbox, Clock clock) {
        this.transitions = new OrderTransitions(inbox, orders, outbox, clock);
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException if the event was already processed
     * @throws OrderNotFoundException if the order does not exist (semantic error)
     */
    @Transactional
    public SagaEventOutcome execute(EventReceipt receipt, OrderId orderId, RejectionReason reason) {
        Objects.requireNonNull(reason, "reason");
        return transitions.apply(
                receipt, orderId, (order, now) -> order.onReservationRejected(reason.toCancellationReason(), now));
    }
}
