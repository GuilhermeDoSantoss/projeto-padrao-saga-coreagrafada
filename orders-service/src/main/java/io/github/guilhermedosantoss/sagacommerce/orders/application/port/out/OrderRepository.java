package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.util.Optional;

/** Persistence of the {@link Order} aggregate. Writes must run inside the caller's transaction. */
public interface OrderRepository {

    /** Inserts a new order and flushes it, so later statements of the transaction can reference it. */
    void add(Order order);

    Optional<Order> findById(OrderId id);

    /**
     * Reads the order with an exclusive row lock held until the transaction ends ({@code SELECT ... FOR UPDATE}):
     * two saga events about the same order are decided one after the other, each on the latest committed state.
     */
    Optional<Order> lockById(OrderId id);

    /**
     * Stores a transition of an order read with {@link #lockById} in the same transaction. Writes only the
     * columns a transition owns: {@code stalled_since} belongs to the local reconciliation and is never touched.
     */
    void update(Order order);
}
