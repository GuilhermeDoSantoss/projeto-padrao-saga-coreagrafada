package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/** Returns the persisted state of an order, which may be intermediate while the saga runs. */
public class GetOrderUseCase {

    private final OrderRepository orders;

    public GetOrderUseCase(OrderRepository orders) {
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    /** @throws OrderNotFoundException if the order does not exist */
    @Transactional(readOnly = true)
    public OrderView execute(OrderId id) {
        return orders.findById(id).map(OrderView::of).orElseThrow(() -> new OrderNotFoundException(id));
    }
}
