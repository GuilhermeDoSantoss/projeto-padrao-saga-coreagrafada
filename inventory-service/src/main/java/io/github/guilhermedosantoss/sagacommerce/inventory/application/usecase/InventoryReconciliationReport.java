package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.util.List;

/**
 * Outcome of one reconciliation run.
 *
 * @param agedCount all aged reservations; {@code agedSample} lists the oldest ones only
 */
public record InventoryReconciliationReport(
        long agedCount, List<AgedReservation> agedSample, List<StockInvariantViolation> violations) {

    public InventoryReconciliationReport {
        agedSample = List.copyOf(agedSample);
        violations = List.copyOf(violations);
    }
}
