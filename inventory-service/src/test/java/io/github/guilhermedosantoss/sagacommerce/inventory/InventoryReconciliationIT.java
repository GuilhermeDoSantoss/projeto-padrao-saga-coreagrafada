package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.InventoryReconciliationReport;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReconcileInventoryUseCase;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Local reconciliation of Inventory against real PostgreSQL: old reservations are reported and never released
 * (D14), and a product whose balances disagree with its reservations (INV-13) is detected.
 */
class InventoryReconciliationIT extends InventoryIntegrationTest {

    @Autowired
    private ReconcileInventoryUseCase reconcile;

    @Test
    void anOldReservationIsReportedButItsStockIsNeverReleased() {
        UUID product = createProduct("Reconciled keyboard", 9_900, 5);
        UUID order = UUID.randomUUID();
        publish("orders.created", order, ordersCreated(UUID.randomUUID(), order, product, 2));
        awaitReservation(order);
        jdbc.update(
                "UPDATE stock_reservations SET created_at = ? WHERE order_id = ?",
                Instant.now().minus(Duration.ofHours(2)).atOffset(ZoneOffset.UTC),
                order);

        InventoryReconciliationReport report = reconcile.run();

        assertThat(report.agedCount()).isGreaterThanOrEqualTo(1);
        assertThat(report.agedSample()).anySatisfy(r -> assertThat(r.orderId()).isEqualTo(order));
        assertThat(reservationStatus(order)).as("never released by age").isEqualTo("RESERVED");
        assertThat(balances(product)).containsExactly(3, 2, 0);
    }

    @Test
    void balancesThatDisagreeWithTheReservationsAreDetected() {
        UUID product = createProduct("Corrupted mouse", 4_900, 5);
        UUID order = UUID.randomUUID();
        publish("orders.created", order, ordersCreated(UUID.randomUUID(), order, product, 1));
        awaitReservation(order);
        assertThat(violationsOf(product)).isEmpty();

        // a defect writes the balances behind the reservations' back (CHECKs allow it: 4 + 1 + 0 still >= 0)
        jdbc.update(
                "UPDATE stock_levels SET reserved = reserved + 1, available = available - 1 WHERE product_id = ?",
                product);
        try {
            assertThat(violationsOf(product)).singleElement().satisfies(v -> {
                assertThat(v.reserved()).isEqualTo(2);
                assertThat(v.reservedByReservations()).isEqualTo(1);
            });
        } finally {
            jdbc.update(
                    "UPDATE stock_levels SET reserved = reserved - 1, available = available + 1 WHERE product_id = ?",
                    product);
        }
        assertThat(violationsOf(product)).isEmpty();
    }

    private List<io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockInvariantViolation>
            violationsOf(UUID product) {
        return reconcile.run().violations().stream()
                .filter(v -> v.productId().equals(product))
                .toList();
    }
}
