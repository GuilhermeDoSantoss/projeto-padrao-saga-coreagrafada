package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import java.time.Clock;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code inventory.released} → {@code CANCELLED} with {@code PAYMENT_DENIED}. Accepted from {@code PENDING} as
 * well, because the release may be consumed before {@code payments.denied} (independent consumer groups); the
 * release always names the payment whose denial caused it.
 */
public class CompleteOrderCancellationUseCase {

    private final OrderTransitions transitions;

    public CompleteOrderCancellationUseCase(
            ProcessedEvents inbox, OrderRepository orders, OrderEventOutbox outbox, Clock clock) {
        this.transitions = new OrderTransitions(inbox, orders, outbox, clock);
    }

    /**
     * @param releasedAt when Inventory released the stock ({@code occurredAt} of the event)
     * @throws io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException if the event was already processed
     * @throws OrderNotFoundException if the order does not exist (semantic error)
     */
    @Transactional
    public SagaEventOutcome execute(
            EventReceipt receipt, OrderId orderId, PaymentId payment, ReservationId reservation, Instant releasedAt) {
        return transitions.apply(
                receipt, orderId, (order, now) -> order.onStockReleased(payment, reservation, releasedAt, now));
    }
}
