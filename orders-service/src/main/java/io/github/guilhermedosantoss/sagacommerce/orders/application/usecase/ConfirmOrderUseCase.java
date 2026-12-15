package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Money;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code payments.authorized} → {@code PENDING → CONFIRMED} and {@code orders.confirmed} in the same local
 * transaction (blueprint §13.1, ADR-008). A late authorization of a cancelling or cancelled order is an
 * {@code ANOMALY} and never revives it (invariant 8).
 */
public class ConfirmOrderUseCase {

    private final OrderTransitions transitions;

    public ConfirmOrderUseCase(ProcessedEvents inbox, OrderRepository orders, OrderEventOutbox outbox, Clock clock) {
        this.transitions = new OrderTransitions(inbox, orders, outbox, clock);
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException if the event was already processed
     * @throws OrderNotFoundException if the order does not exist (semantic error)
     */
    @Transactional
    public SagaEventOutcome execute(
            EventReceipt receipt, OrderId orderId, PaymentId payment, ReservationId reservation, Money amount) {
        return transitions.apply(
                receipt, orderId, (order, now) -> order.onPaymentAuthorized(payment, reservation, amount, now));
    }
}
