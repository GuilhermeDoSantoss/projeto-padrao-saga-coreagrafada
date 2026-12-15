package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;

/** Transactional inbox (ADR-006); joins the caller's transaction. */
public interface ProcessedEvents {

    /**
     * First statement of the consumer transaction.
     *
     * @throws DuplicateEventException if this consumer already processed the event
     */
    void register(EventReceipt receipt, OrderId orderId);

    /** Records a {@code NO_OP} or {@code ANOMALY} outcome ({@code APPLIED} is the default). */
    void recordOutcome(EventReceipt receipt, String outcome);
}
