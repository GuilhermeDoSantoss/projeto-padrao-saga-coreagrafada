package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.TransitionResult;
import java.util.Objects;

/** What a consumed saga event did to the order: the transition result and the resulting state. */
public record SagaEventOutcome(TransitionResult result, OrderId orderId, OrderStatus status) {

    public SagaEventOutcome {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(status, "status");
    }
}
