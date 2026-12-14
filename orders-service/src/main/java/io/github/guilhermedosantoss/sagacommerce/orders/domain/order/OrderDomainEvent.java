package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;

/** Facts recorded by the {@link Order} aggregate, drained by the application layer into the outbox. */
public sealed interface OrderDomainEvent permits OrderPlaced, OrderConfirmed {

    OrderId orderId();

    Instant occurredAt();
}
