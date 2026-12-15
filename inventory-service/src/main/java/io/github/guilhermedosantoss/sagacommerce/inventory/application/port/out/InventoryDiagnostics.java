package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AgedReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockInvariantViolation;
import java.time.Instant;
import java.util.List;

/** Read-only local reconciliation queries of Inventory (ADR-014 §5). Nothing here changes a balance. */
public interface InventoryDiagnostics {

    /** {@code RESERVED} reservations created before {@code createdBefore}, oldest first, at most {@code limit}. */
    List<AgedReservation> agedReservations(Instant createdBefore, int limit);

    long countAgedReservations(Instant createdBefore);

    /**
     * INV-13: per product, {@code reserved} must equal the sum of its {@code RESERVED} reservations and {@code sold}
     * the sum of its {@code CONFIRMED} ones. Returns every product where it does not.
     */
    List<StockInvariantViolation> stockInvariantViolations();
}
