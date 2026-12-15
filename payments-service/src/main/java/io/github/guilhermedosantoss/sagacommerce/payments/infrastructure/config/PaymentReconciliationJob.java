package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentBacklog;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentReconciliationReport;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ReconcilePaymentsUseCase;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the Payments reconciliation on a schedule and reports it: gauges {@code saga.payments.unknown},
 * {@code saga.payments.manual.review}, {@code saga.payments.overdue}, {@code saga.payments.expired.leases} and
 * {@code saga.payments.provider.mismatches}; WARN when work is overdue (the worker is not keeping up) and ERROR per
 * provider mismatch. It never changes a payment.
 */
@Component
final class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    private final SagaStepObserver steps;

    private final ReconcilePaymentsUseCase reconcile;
    private final AtomicReference<PaymentReconciliationReport> last =
            new AtomicReference<>(new PaymentReconciliationReport(new PaymentBacklog(0, 0, 0, 0), 0, List.of()));

    PaymentReconciliationJob(
            ReconcilePaymentsUseCase reconcile, MeterRegistry meters, ObjectProvider<SagaStepObserver> steps) {
        this.steps = steps.getIfAvailable(SagaStepObserver::noop);
        this.reconcile = reconcile;
        gauge(
                meters,
                "saga.payments.unknown",
                "Payments without a definitive answer (never a refusal)",
                () -> last.get().backlog().unknown());
        gauge(meters, "saga.payments.manual.review", "UNKNOWN payments flagged for a person", () -> last.get()
                .backlog()
                .manualReview());
        gauge(
                meters,
                "saga.payments.overdue",
                "PENDING/UNKNOWN payments overdue: the worker is not keeping up",
                () -> last.get().backlog().overdue());
        gauge(meters, "saga.payments.expired.leases", "PROCESSING payments whose worker crashed", () -> last.get()
                .backlog()
                .expiredLeases());
        gauge(
                meters,
                "saga.payments.provider.mismatches",
                "Final decisions the provider does not confirm",
                () -> last.get().mismatches().size());
    }

    @Scheduled(
            initialDelayString = "${saga.payments.reconciliation.interval:1m}",
            fixedDelayString = "${saga.payments.reconciliation.interval:1m}")
    void run() {
        try {
            steps.reconciliation("payments", this::runNow);
        } catch (RuntimeException ex) {
            log.warn("Payment reconciliation failed; will retry on the next run: {}", ex.toString());
        }
    }

    PaymentReconciliationReport runNow() {
        PaymentReconciliationReport report = reconcile.run();
        last.set(report);
        PaymentBacklog backlog = report.backlog();
        if (backlog.overdue() > 0 || backlog.expiredLeases() > 0) {
            log.warn(
                    "{} payment(s) overdue and {} with an expired lease: is the payment worker running?",
                    backlog.overdue(),
                    backlog.expiredLeases());
        }
        if (backlog.manualReview() > 0) {
            log.warn(
                    "{} UNKNOWN payment(s) flagged for manual review; they keep reconciling and are never turned"
                            + " into a refusal (runbook: docs/operations/dlt-runbook.md)",
                    backlog.manualReview());
        }
        report.mismatches()
                .forEach(m -> log.error(
                        "Provider mismatch for payment {}: local {} at {}, {}",
                        m.payment().paymentId(),
                        m.payment().status(),
                        m.payment().finalizedAt(),
                        m.providerAnswer()));
        return report;
    }

    private static void gauge(
            MeterRegistry meters, String name, String description, java.util.function.Supplier<Number> value) {
        Gauge.builder(name, value).description(description).register(meters);
    }
}
