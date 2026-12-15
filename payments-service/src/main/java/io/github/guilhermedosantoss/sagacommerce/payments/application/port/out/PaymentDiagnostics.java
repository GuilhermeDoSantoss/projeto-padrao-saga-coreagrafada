package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.FinalizedPayment;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentBacklog;
import java.time.Instant;
import java.util.List;

/** Read-only queries of the local reconciliation of Payments (ADR-014 §5). */
public interface PaymentDiagnostics {

    /** Counts of payments that are not final yet or need attention, as of {@code now}. */
    PaymentBacklog backlog(Instant now, Instant overdueBefore);

    /** {@code AUTHORIZED} and {@code DENIED} payments finalized at or after {@code since}, oldest first. */
    List<FinalizedPayment> finalizedSince(Instant since, int limit);
}
