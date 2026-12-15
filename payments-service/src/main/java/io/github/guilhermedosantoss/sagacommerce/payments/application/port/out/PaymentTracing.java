package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.util.function.Supplier;

/**
 * Runs one payment attempt in the trace of the request that created the payment (ADR-010). The worker picks the
 * payment up later, on another thread and maybe another instance, so the context comes from the payment itself and not
 * from the thread: the implementation reads it, outside the claim transaction, and a failure to read it only starts a
 * new trace. Observability only: an implementation must run {@code work} exactly once and return its result
 * unchanged, whatever happens to the telemetry.
 */
public interface PaymentTracing {

    /** Runs the work without tracing. */
    PaymentTracing NONE = new PaymentTracing() {
        @Override
        public <T> T inAttempt(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Supplier<T> work) {
            return work.get();
        }
    };

    <T> T inAttempt(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Supplier<T> work);
}
