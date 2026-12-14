package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.util.Optional;

/** Persistence of the {@link Order} aggregate. Writes must run inside the caller's transaction. */
public interface OrderRepository {

    /** Inserts a new order and flushes it, so later statements of the transaction can reference it. */
    void add(Order order);

    Optional<Order> findById(OrderId id);
}
