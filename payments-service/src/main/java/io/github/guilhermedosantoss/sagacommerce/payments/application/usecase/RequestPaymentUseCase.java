package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentRepository;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code inventory.reserved} → a durable {@code PENDING} payment (RegisterPaymentRequest, ADR-009 step 1). Only
 * the inbox row and the payment are written: the provider is called later by the worker, outside any transaction.
 * {@code UNIQUE(order_id)} keeps a single payment per order even if the same fact arrives with another eventId.
 */
public class RequestPaymentUseCase {

    private final ProcessedEvents inbox;
    private final PaymentRepository payments;
    private final IdGenerator ids;
    private final Clock clock;

    public RequestPaymentUseCase(ProcessedEvents inbox, PaymentRepository payments, IdGenerator ids, Clock clock) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.DuplicateEventException if the event was already processed
     * @throws io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAlreadyRequestedException if a concurrent request won the race
     */
    @Transactional
    public RequestOutcome execute(RequestPaymentCommand command) {
        inbox.register(command.receipt(), command.orderId());
        Optional<Payment> existing = payments.findByOrderId(command.orderId());
        if (existing.isPresent()) {
            Payment payment = existing.get();
            String result = payment.matches(command.reservationId(), command.amount()) ? "NO_OP" : "ANOMALY";
            inbox.recordOutcome(command.receipt(), result);
            return new RequestOutcome(
                    result, payment.id().value(), payment.status().name());
        }
        Payment payment = Payment.request(
                new PaymentId(ids.next()),
                command.orderId(),
                command.reservationId(),
                command.customerId(),
                command.amount(),
                command.paymentType(),
                command.receipt().eventId(),
                clock.instant());
        payments.add(payment);
        return new RequestOutcome(
                "APPLIED", payment.id().value(), payment.status().name());
    }
}
