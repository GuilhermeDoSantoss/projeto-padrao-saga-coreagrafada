package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.TracedOperation;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.W3cTraceContext;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentTracing;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.MDC;

/**
 * {@link PaymentTracing} on the shared {@link MessageTracing}: a {@code payment attempt} span, child of the context
 * stored with the payment, with {@code paymentId} in the logging MDC while the attempt runs. The provider call, the
 * result transaction and the outbox row written by it (payments.authorized / payments.denied) all join this span, so a
 * reconciliation hours later still appears in the original saga trace.
 */
final class TracedPaymentAttempts implements PaymentTracing {

    static final String PAYMENT_ID = "paymentId";

    private final MessageTracing tracing;
    private final Function<PaymentId, Optional<String>> storedContext;

    /** @param storedContext the {@code traceparent} stored with a payment; must not throw */
    TracedPaymentAttempts(MessageTracing tracing, Function<PaymentId, Optional<String>> storedContext) {
        this.tracing = Objects.requireNonNull(tracing, "tracing");
        this.storedContext = Objects.requireNonNull(storedContext, "storedContext");
    }

    @Override
    public <T> T inAttempt(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Supplier<T> work) {
        TracedOperation span = tracing.start(
                "payment attempt",
                W3cTraceContext.of(storedContext.apply(paymentId).orElse(null), null),
                Map.of(
                        "saga.payment.id", paymentId.value().toString(),
                        "payment.attempt", Integer.toString(attemptNumber),
                        "payment.operation", operation.name()));
        try (MDC.MDCCloseable ignored =
                MDC.putCloseable(PAYMENT_ID, paymentId.value().toString())) {
            return span.inScope(work);
        } catch (RuntimeException ex) {
            span.fail(ex);
            throw ex;
        } finally {
            span.end();
        }
    }
}
