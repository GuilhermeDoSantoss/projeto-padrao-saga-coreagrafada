package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderSnapshot;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.TransitionResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared unit of work of every saga event Orders consumes. Runs in the caller's transaction:
 *
 * <ol>
 *   <li>inbox insert (first statement; a duplicate rolls the transaction back);
 *   <li>lock the order row ({@code FOR UPDATE}), so concurrent events about the same order are serialized and
 *       each one is decided on the latest committed state (PEND-F2-08);
 *   <li>the domain decides the transition; the order and its events are stored only when it is {@code APPLIED},
 *       otherwise the inbox records the {@code NO_OP} or {@code ANOMALY} outcome.
 * </ol>
 */
final class OrderTransitions {

    @FunctionalInterface
    interface Transition {
        TransitionResult apply(Order order, Instant now);
    }

    private final ProcessedEvents inbox;
    private final OrderRepository orders;
    private final OrderEventOutbox outbox;
    private final Clock clock;

    OrderTransitions(ProcessedEvents inbox, OrderRepository orders, OrderEventOutbox outbox, Clock clock) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws OrderNotFoundException if no order has this id: a downstream event always follows the order's
     *     creation, so a missing order is a semantic error, never a reason to create one
     */
    SagaEventOutcome apply(EventReceipt receipt, OrderId orderId, Transition transition) {
        inbox.register(receipt, orderId);
        Order order = orders.lockById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
        TransitionResult result = transition.apply(order, clock.instant());
        if (result == TransitionResult.APPLIED) {
            orders.update(order);
            order.pullDomainEvents().forEach(event -> outbox.record(event, receipt.eventId()));
        } else {
            inbox.recordOutcome(receipt, result);
        }
        return new SagaEventOutcome(result, orderId, order.status(), completion(order, result));
    }

    /** The saga ended with this transition: only an applied transition into a terminal state completes it. */
    private static Optional<SagaEventOutcome.SagaCompletion> completion(Order order, TransitionResult result) {
        if (result != TransitionResult.APPLIED || !order.status().isTerminal()) {
            return Optional.empty();
        }
        OrderSnapshot snapshot = order.snapshot();
        String outcome = order.status() == OrderStatus.CONFIRMED
                ? "CONFIRMED"
                : "CANCELLED_" + snapshot.cancellationReason().name();
        return Optional.of(new SagaEventOutcome.SagaCompletion(
                outcome, Duration.between(snapshot.createdAt(), snapshot.updatedAt())));
    }
}
