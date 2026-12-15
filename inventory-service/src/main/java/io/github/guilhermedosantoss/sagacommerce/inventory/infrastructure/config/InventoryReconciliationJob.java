package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.InventoryReconciliationReport;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReconcileInventoryUseCase;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the Inventory reconciliation on a schedule and reports it: gauges {@code saga.inventory.reservations.aged}
 * and {@code saga.inventory.invariant.violations}, a WARN for aged reservations and an ERROR per INV-13 violation.
 * Read-only: it never releases or confirms anything (D14).
 */
@Component
final class InventoryReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(InventoryReconciliationJob.class);

    private final SagaStepObserver steps;

    private final ReconcileInventoryUseCase reconcile;
    private final AtomicReference<InventoryReconciliationReport> last =
            new AtomicReference<>(new InventoryReconciliationReport(0, java.util.List.of(), java.util.List.of()));

    InventoryReconciliationJob(
            ReconcileInventoryUseCase reconcile, MeterRegistry meters, ObjectProvider<SagaStepObserver> steps) {
        this.steps = steps.getIfAvailable(SagaStepObserver::noop);
        this.reconcile = reconcile;
        Gauge.builder("saga.inventory.reservations.aged", () -> last.get().agedCount())
                .description("Reservations still RESERVED after the configured age (never released by age, D14)")
                .register(meters);
        Gauge.builder(
                        "saga.inventory.invariant.violations",
                        () -> last.get().violations().size())
                .description("Products whose balances disagree with their reservations (INV-13)")
                .register(meters);
    }

    @Scheduled(
            initialDelayString = "${saga.inventory.reconciliation.interval:1m}",
            fixedDelayString = "${saga.inventory.reconciliation.interval:1m}")
    void run() {
        try {
            steps.reconciliation("inventory", this::runNow);
        } catch (RuntimeException ex) {
            log.warn("Inventory reconciliation failed; will retry on the next run: {}", ex.toString());
        }
    }

    InventoryReconciliationReport runNow() {
        InventoryReconciliationReport report = reconcile.run();
        last.set(report);
        if (report.agedCount() > 0) {
            log.warn(
                    "{} reservation(s) still RESERVED past the reconciliation age; oldest: {}. Stock is NOT released"
                            + " by age; check the payment and the dead-letter topics",
                    report.agedCount(),
                    report.agedSample().stream()
                            .map(r -> "order " + r.orderId() + " since " + r.createdAt())
                            .toList());
        }
        report.violations()
                .forEach(v -> log.error(
                        "INV-13 violated for product {}: reserved={} but RESERVED reservations sum {}; sold={} but CONFIRMED"
                                + " reservations sum {}",
                        v.productId(),
                        v.reserved(),
                        v.reservedByReservations(),
                        v.sold(),
                        v.soldByReservations()));
        return report;
    }
}
