package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryDiagnostics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Local reconciliation of Inventory (ADR-014 §5, decision D14): reports reservations still {@code RESERVED} after
 * {@code agedAfter} and checks INV-13 on every product. It <strong>never releases stock</strong>: an old reservation
 * may belong to a payment that is {@code UNKNOWN} and still gets authorized, and only {@code payments.denied} (a
 * definitive refusal) authorizes the compensation. Releasing by age could contradict a confirmation that is on its
 * way.
 */
public final class ReconcileInventoryUseCase {

    private final InventoryDiagnostics diagnostics;
    private final Clock clock;
    private final Duration agedAfter;
    private final int sampleSize;

    public ReconcileInventoryUseCase(
            InventoryDiagnostics diagnostics, Clock clock, Duration agedAfter, int sampleSize) {
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.agedAfter = Objects.requireNonNull(agedAfter, "agedAfter");
        if (agedAfter.isNegative() || agedAfter.isZero() || sampleSize < 1) {
            throw new IllegalArgumentException("aged-after must be positive and sample-size >= 1");
        }
        this.sampleSize = sampleSize;
    }

    public InventoryReconciliationReport run() {
        Instant cutoff = clock.instant().minus(agedAfter);
        return new InventoryReconciliationReport(
                diagnostics.countAgedReservations(cutoff),
                diagnostics.agedReservations(cutoff, sampleSize),
                diagnostics.stockInvariantViolations());
    }
}
