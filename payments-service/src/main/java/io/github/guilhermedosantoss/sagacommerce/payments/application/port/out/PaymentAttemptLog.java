package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.time.Instant;

/** Audit trail of provider attempts ({@code payment_attempts}). */
public interface PaymentAttemptLog {

    void started(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Instant startedAt);

    /**
     * @param result {@code AUTHORIZED}, {@code DENIED}, {@code UNKNOWN} or {@code FENCED} (result discarded, or not
     *     obtained because the lease ran out); only an attempt without a result is updated
     * @param detail error or provider detail, {@code null} when not applicable
     */
    void finished(PaymentId paymentId, int attemptNumber, String result, String detail, Instant finishedAt);
}
