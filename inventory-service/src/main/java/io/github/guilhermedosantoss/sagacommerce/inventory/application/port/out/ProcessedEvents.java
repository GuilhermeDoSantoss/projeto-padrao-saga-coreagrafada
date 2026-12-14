package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;

/** Transactional inbox (ADR-006); both methods join the caller's transaction. */
public interface ProcessedEvents {

    /**
     * Registers the delivery; must be the first statement of the consumer transaction.
     *
     * @throws DuplicateEventException if this consumer already processed the event
     */
    void register(EventReceipt receipt, OrderId orderId);

    /** Records a {@code NO_OP} or {@code ANOMALY} outcome ({@code APPLIED} is the default). */
    void recordOutcome(EventReceipt receipt, TransitionResult outcome);
}
