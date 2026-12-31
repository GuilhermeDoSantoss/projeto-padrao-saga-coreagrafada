package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentBacklog;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentReconciliationReport;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ReconcilePaymentsUseCase;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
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
 * {@code saga.payments.provider.mismatches}, {@code saga.payments.provider.unanswered} and {@code
 * saga.payments.provider.check.lag}; WARN when work is overdue (the worker is not keeping up) and ERROR per
 * provider mismatch. It never changes a payment.
 */
@Component
final class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    private final SagaStepObserver steps;

    private final ReconcilePaymentsUseCase reconcile;
    private final AtomicReference<PaymentReconciliationReport> last =
            new AtomicReference<>(new PaymentReconciliationReport(
                    new PaymentBacklog(0, 0, 0, 0), 0, List.of(), 0, 0, Duration.ZERO, Duration.ZERO));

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
        gauge(
                meters,
                "saga.payments.provider.unanswered",
                "Finalized payments the provider has not confirmed yet (asked again on the next runs)",
                () -> last.get().unanswered());
        Gauge.builder(
                        "saga.payments.provider.check.lag",
                        () -> last.get().checkLag().toSeconds())
                .description("How far the check of final decisions is behind the newest one; 0 when it has caught up")
                .baseUnit("seconds")
                .register(meters);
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
        if (report.expiredUnconfirmed() > 0) {
            log.warn(
                    "{} finalized payment(s) left the check window without any answer from the provider: not confirmed",
                    report.expiredUnconfirmed());
        }
        if (!report.skipped().isZero()) {
            log.warn(
                    "Payments finalized during {} left the check window unchecked: they are finalized faster than they"
                            + " are checked (saga.payments.reconciliation.check-limit and check-budget)",
                    report.skipped());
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
