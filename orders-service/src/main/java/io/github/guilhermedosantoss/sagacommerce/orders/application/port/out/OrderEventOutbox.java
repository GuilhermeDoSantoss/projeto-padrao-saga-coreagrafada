package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderDomainEvent;
import java.util.UUID;

/** Records domain events as integration events in the transactional outbox (ADR-005). */
public interface OrderEventOutbox {

    /**
     * Must be called inside the transaction that changed the order.
     *
     * @param causationId id of the consumed event that caused this one, or {@code null} when the cause is an
     *     HTTP request (the first event of the saga)
     */
    void record(OrderDomainEvent event, UUID causationId);
}
