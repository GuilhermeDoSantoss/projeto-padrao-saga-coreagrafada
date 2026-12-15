package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.FinalizedPayment;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentBacklog;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import java.time.Instant;
import java.util.List;

/** Read-only queries of the local reconciliation of Payments (ADR-014 §5). */
public interface PaymentDiagnostics {

    /** Counts of payments that are not final yet or need attention, as of {@code now}. */
    PaymentBacklog backlog(Instant now, Instant overdueBefore);

    /**
     * {@code AUTHORIZED} and {@code DENIED} payments in {@code (finalizedAt, paymentId)} order, strictly after the
     * given position (keyset pagination, so a long backlog is read page by page and never starves).
     *
     * @param afterPaymentId the last payment already read at {@code afterFinalizedAt}, or {@code null} to start at
     *     {@code afterFinalizedAt} inclusive
     * @param finalizedUntil only payments finalized at or before this instant
     */
    List<FinalizedPayment> finalizedAfter(
            Instant afterFinalizedAt, PaymentId afterPaymentId, Instant finalizedUntil, int limit);
}
