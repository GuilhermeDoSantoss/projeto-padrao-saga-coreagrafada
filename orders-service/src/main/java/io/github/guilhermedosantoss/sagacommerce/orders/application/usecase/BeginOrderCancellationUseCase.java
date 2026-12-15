package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code payments.denied} → {@code PENDING → CANCELLATION_PENDING}. The order is not cancelled yet: it waits for
 * the durable evidence of the compensation, {@code inventory.released} (invariant 7).
 */
public class BeginOrderCancellationUseCase {

    private final OrderTransitions transitions;

    public BeginOrderCancellationUseCase(
            ProcessedEvents inbox, OrderRepository orders, OrderEventOutbox outbox, Clock clock) {
        this.transitions = new OrderTransitions(inbox, orders, outbox, clock);
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException if the event was already processed
     * @throws OrderNotFoundException if the order does not exist (semantic error)
     */
    @Transactional
    public SagaEventOutcome execute(
            EventReceipt receipt, OrderId orderId, PaymentId payment, ReservationId reservation) {
        return transitions.apply(receipt, orderId, (order, now) -> order.onPaymentDenied(payment, reservation, now));
    }
}
