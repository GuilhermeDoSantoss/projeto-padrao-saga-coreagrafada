package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory {@link OrderRepository} for use case tests. Stores snapshots, so every read rebuilds the aggregate
 * as the database adapter does, and refuses an update of an order that was not locked first.
 */
final class InMemoryOrders implements OrderRepository {

    final Map<OrderId, OrderSnapshot> byId = new HashMap<>();
    private OrderId locked;

    @Override
    public void add(Order order) {
        byId.put(order.id(), order.snapshot());
    }

    @Override
    public Optional<Order> findById(OrderId id) {
        return Optional.ofNullable(byId.get(id)).map(Order::restore);
    }

    @Override
    public Optional<Order> lockById(OrderId id) {
        locked = id;
        return findById(id);
    }

    @Override
    public void update(Order order) {
        if (!order.id().equals(locked)) {
            throw new IllegalStateException("update without lock");
        }
        byId.put(order.id(), order.snapshot());
    }

    Order get(OrderId id) {
        return Order.restore(byId.get(id));
    }
}
