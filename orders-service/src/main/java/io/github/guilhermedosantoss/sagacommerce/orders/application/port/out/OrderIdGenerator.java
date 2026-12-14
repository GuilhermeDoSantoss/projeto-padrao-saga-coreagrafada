package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;

/** Generates time-ordered order identities (UUIDv7). */
public interface OrderIdGenerator {

    OrderId next();
}
