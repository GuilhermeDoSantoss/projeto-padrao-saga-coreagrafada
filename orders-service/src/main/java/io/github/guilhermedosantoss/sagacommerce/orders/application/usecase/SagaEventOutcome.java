package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.TransitionResult;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * What a consumed saga event did to the order: the transition result and the resulting state.
 *
 * @param completion present only when this event moved the order to a terminal state
 */
public record SagaEventOutcome(
        TransitionResult result, OrderId orderId, OrderStatus status, Optional<SagaCompletion> completion) {

    public SagaEventOutcome {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(completion, "completion");
    }

    public SagaEventOutcome(TransitionResult result, OrderId orderId, OrderStatus status) {
        this(result, orderId, status, Optional.empty());
    }

    /**
     * End of a saga, measured on the order's durable timestamps: from {@code created_at} (the order was persisted) to
     * the {@code updated_at} written by the terminal transition, so a redelivery or a replay never measures again.
     *
     * @param outcome {@code CONFIRMED}, or {@code CANCELLED_} followed by the cancellation reason
     */
    public record SagaCompletion(String outcome, Duration duration) {

        public SagaCompletion {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(duration, "duration");
        }
    }
}
