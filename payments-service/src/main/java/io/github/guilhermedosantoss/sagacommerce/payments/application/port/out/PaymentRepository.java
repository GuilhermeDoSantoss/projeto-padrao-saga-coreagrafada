package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Payment persistence. Every method joins the caller's transaction. */
public interface PaymentRepository {

    /** @throws PaymentAlreadyRequestedException if the order already has a payment */
    void add(Payment payment);

    Optional<Payment> findByOrderId(OrderId orderId);

    /** Reads and locks one payment until the end of the transaction. */
    Optional<Payment> lockById(PaymentId id);

    /**
     * Locks up to {@code limit} payments a worker may claim now, skipping rows locked by other workers: {@code
     * PENDING} or {@code UNKNOWN} payments that are due, and {@code PROCESSING} payments whose lease expired.
     */
    List<Payment> lockClaimable(Instant now, int limit);

    /** Stores a started attempt together with the lease of the worker that runs it. */
    void saveClaim(Payment payment, String leaseOwner, Instant leaseUntil);

    /** Stores the result of an attempt and releases the lease. */
    void saveResult(Payment payment);
}
