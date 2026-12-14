package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/** The database is the last line of defence of the Inventory invariants (INV-01, INV-02, INV-03). */
class InventorySchemaIT extends InventoryIntegrationTest {

    private final Timestamp now = Timestamp.from(Instant.now());

    @Test
    void balancesCanNeverBeNegative() {
        UUID product = createProduct("Constraint balances", 1_000, 1);

        assertThatThrownBy(() -> jdbc.update("UPDATE stock_levels SET available = -1 WHERE product_id = ?", product))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_stock_levels_available_non_negative");
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_levels SET reserved = -1 WHERE product_id = ?", product))
                .hasMessageContaining("ck_stock_levels_reserved_non_negative");
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_levels SET sold = -1 WHERE product_id = ?", product))
                .hasMessageContaining("ck_stock_levels_sold_non_negative");
    }

    @Test
    void productsNeedAPositiveBrlPrice() {
        assertThatThrownBy(() -> insertProduct(0, "BRL")).hasMessageContaining("ck_products_unit_price_positive");
        assertThatThrownBy(() -> insertProduct(100, "USD")).hasMessageContaining("ck_products_currency");
    }

    @Test
    void anOrderHasAtMostOneDecision() {
        UUID order = UUID.randomUUID();
        insertReservation(order, "REJECTED", "PRODUCT_NOT_FOUND", null, null);

        assertThatThrownBy(() -> insertReservation(order, "REJECTED", "INSUFFICIENT_STOCK", null, null))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_stock_reservations_order");
    }

    @Test
    void rejectionReasonExistsExactlyForRejectedDecisions() {
        assertThatThrownBy(() -> insertReservation(UUID.randomUUID(), "REJECTED", null, null, null))
                .hasMessageContaining("ck_stock_reservations_rejection_reason");
        assertThatThrownBy(() -> insertReservation(UUID.randomUUID(), "RESERVED", "INSUFFICIENT_STOCK", 100L, 200L))
                .hasMessageContaining("ck_stock_reservations_rejection_reason");
        assertThatThrownBy(() -> insertReservation(UUID.randomUUID(), "REJECTED", "OUT_OF_LUCK", null, null))
                .hasMessageContaining("ck_stock_reservations_rejection_reason");
    }

    @Test
    void anAcceptedReservationNeedsAConsistentPriceSnapshot() {
        assertThatThrownBy(() -> insertReservation(UUID.randomUUID(), "RESERVED", null, 100L, 150L))
                .hasMessageContaining("ck_stock_reservations_price_snapshot");
        assertThatThrownBy(() -> insertReservation(UUID.randomUUID(), "RESERVED", null, null, null))
                .hasMessageContaining("ck_stock_reservations_price_snapshot");
    }

    @Test
    void aRejectedDecisionNeverCarriesAPrice() {
        assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO stock_reservations (id, order_id, product_id, quantity, unit_price_cents,
                            total_amount_cents, currency, status, rejection_reason, created_at, updated_at)
                        VALUES (?, ?, ?, 2, 100, 200, 'BRL', 'REJECTED', 'INSUFFICIENT_STOCK', ?, ?)
                        """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), now, now))
                .hasMessageContaining("ck_stock_reservations_rejected_without_price");
    }

    @Test
    void nonTerminalDecisionsHaveNoTerminalTimestamps() {
        UUID order = UUID.randomUUID();
        insertReservation(order, "RESERVED", null, 100L, 200L);

        assertThatThrownBy(() ->
                        jdbc.update("UPDATE stock_reservations SET confirmed_at = ? WHERE order_id = ?", now, order))
                .hasMessageContaining("ck_stock_reservations_terminal_timestamps");
    }

    @Test
    void aReservationIsNeverBothConfirmedAndReleased() {
        UUID order = UUID.randomUUID();
        insertReservation(order, "RESERVED", null, 100L, 200L);

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE stock_reservations SET status = 'CONFIRMED', confirmed_at = ?, released_at = ? WHERE order_id = ?",
                        now,
                        now,
                        order))
                .hasMessageContaining("ck_stock_reservations_terminal_timestamps");
        assertThatThrownBy(() ->
                        jdbc.update("UPDATE stock_reservations SET status = 'RELEASED' WHERE order_id = ?", order))
                .hasMessageContaining("ck_stock_reservations_terminal_timestamps");
    }

    @Test
    void adjustmentKeysAreUniqueAndDeltaIsNeverZero() {
        UUID product = createProduct("Constraint adjustments", 1_000, 1);
        insertAdjustment(product, "constraint-key-1", 1);

        assertThatThrownBy(() -> insertAdjustment(product, "constraint-key-1", 2))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertAdjustment(product, "constraint-key-2", 0))
                .hasMessageContaining("ck_stock_adjustments_delta_not_zero");
        assertThatThrownBy(() -> insertAdjustment(UUID.randomUUID(), "constraint-key-3", 1))
                .hasMessageContaining("fk_stock_adjustments_product");
    }

    private void insertProduct(long price, String currency) {
        jdbc.update(
                "INSERT INTO products (id, name, unit_price_cents, currency, active, created_at, updated_at) VALUES (?, 'p', ?, ?, true, ?, ?)",
                UUID.randomUUID(),
                price,
                currency,
                now,
                now);
    }

    private void insertReservation(UUID order, String status, String reason, Long unitPrice, Long total) {
        jdbc.update(
                """
                INSERT INTO stock_reservations (id, order_id, product_id, quantity, unit_price_cents, total_amount_cents,
                    currency, status, rejection_reason, created_at, updated_at)
                VALUES (?, ?, ?, 2, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                order,
                UUID.randomUUID(),
                unitPrice,
                total,
                unitPrice == null ? null : "BRL",
                status,
                reason,
                now,
                now);
    }

    private void insertAdjustment(UUID product, String key, int delta) {
        jdbc.update("""
                INSERT INTO stock_adjustments (id, product_id, delta, reason, idempotency_key, request_fingerprint,
                    available_after, reserved_after, sold_after, created_at)
                VALUES (?, ?, ?, 'r', ?, ?, 1, 0, 0, ?)
                """, UUID.randomUUID(), product, delta, key, "a".repeat(64), now);
    }
}
