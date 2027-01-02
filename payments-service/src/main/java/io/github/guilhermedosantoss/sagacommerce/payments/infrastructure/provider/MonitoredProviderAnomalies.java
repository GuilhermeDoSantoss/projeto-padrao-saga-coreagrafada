package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderAnomalies;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes provider anomalies visible: an ERROR with the payment and both amounts, which the API leaves out on purpose,
 * and the counter {@code saga.payments.provider.amount.mismatches} behind the alert
 * {@code PaymentProviderAmountMismatch}. The counter exists from startup, so its first increment already alerts.
 */
public final class MonitoredProviderAnomalies implements ProviderAnomalies {

    private static final Logger log = LoggerFactory.getLogger(MonitoredProviderAnomalies.class);

    private final Counter amountMismatches;

    public MonitoredProviderAnomalies(MeterRegistry meters) {
        this.amountMismatches = Counter.builder("saga.payments.provider.amount.mismatches")
                .description("Status answers with a decision for another amount; the payment is held for manual review")
                .register(meters);
    }

    @Override
    public void amountMismatch(PaymentId paymentId, long requestedCents, long recordedCents) {
        amountMismatches.increment();
        log.error(
                "Provider amount mismatch for payment {}: requested {} cents, the provider recorded {} cents; held as"
                        + " UNKNOWN for manual review, never decided or charged again automatically",
                paymentId,
                requestedCents,
                recordedCents);
    }
}
