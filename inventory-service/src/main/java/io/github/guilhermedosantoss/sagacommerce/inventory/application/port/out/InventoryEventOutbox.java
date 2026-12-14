package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import java.util.UUID;

/**
 * Records the integration events of Inventory in the transactional outbox, inside the caller's transaction
 * (ADR-005). The causing event gives {@code causationId} and {@code correlationId}.
 */
public interface InventoryEventOutbox {

    /** {@code inventory.reserved}; customer and payment type are forwarded from {@code orders.created} (event-catalog §7.1). */
    void stockReserved(StockReservation reservation, EventReceipt cause, String customerId, String paymentType);

    /** {@code inventory.insufficient-stock}. */
    void reservationRejected(StockReservation reservation, EventReceipt cause);

    /** {@code inventory.released}, the evidence of compensation. */
    void stockReleased(StockReservation reservation, EventReceipt cause, UUID paymentId);
}
