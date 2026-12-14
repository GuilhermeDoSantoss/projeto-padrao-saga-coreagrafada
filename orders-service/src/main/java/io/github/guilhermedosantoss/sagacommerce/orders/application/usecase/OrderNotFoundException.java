package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;

/** No order with the requested id exists. */
public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(OrderId id) {
        super("order " + id + " not found");
    }
}
