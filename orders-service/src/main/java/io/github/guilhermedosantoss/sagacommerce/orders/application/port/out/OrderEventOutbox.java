package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderDomainEvent;

/** Records domain events as integration events in the transactional outbox (ADR-005). */
public interface OrderEventOutbox {

    /** Must be called inside the transaction that changed the order. */
    void record(OrderDomainEvent event);
}
