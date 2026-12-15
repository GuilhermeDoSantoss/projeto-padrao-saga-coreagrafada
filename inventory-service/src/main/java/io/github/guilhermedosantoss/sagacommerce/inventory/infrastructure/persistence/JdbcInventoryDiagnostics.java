package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AgedReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockInvariantViolation;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link InventoryDiagnostics} on PostgreSQL; plain reads, no locks (a snapshot is enough for a diagnosis). */
@Repository
class JdbcInventoryDiagnostics implements InventoryDiagnostics {

    private final JdbcTemplate jdbc;

    JdbcInventoryDiagnostics(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<AgedReservation> agedReservations(Instant createdBefore, int limit) {
        return jdbc.query(
                """
                SELECT id, order_id, product_id, quantity, created_at FROM stock_reservations
                 WHERE status = 'RESERVED' AND created_at < ?
                 ORDER BY created_at
                 LIMIT ?
                """,
                (rs, row) -> new AgedReservation(
                        rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("product_id", UUID.class),
                        rs.getInt("quantity"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                createdBefore.atOffset(ZoneOffset.UTC),
                limit);
    }

    @Override
    public long countAgedReservations(Instant createdBefore) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM stock_reservations WHERE status = 'RESERVED' AND created_at < ?",
                Long.class,
                createdBefore.atOffset(ZoneOffset.UTC));
        return count == null ? 0 : count;
    }

    @Override
    public List<StockInvariantViolation> stockInvariantViolations() {
        return jdbc.query(
                """
                SELECT l.product_id, l.reserved, l.sold,
                       COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0)  AS reserved_by_reservations,
                       COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'CONFIRMED'), 0) AS sold_by_reservations
                  FROM stock_levels l
                  LEFT JOIN stock_reservations r ON r.product_id = l.product_id
                 GROUP BY l.product_id, l.reserved, l.sold
                HAVING l.reserved <> COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0)
                    OR l.sold <> COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'CONFIRMED'), 0)
                """,
                (rs, row) -> new StockInvariantViolation(
                        rs.getObject("product_id", UUID.class),
                        rs.getInt("reserved"),
                        rs.getLong("reserved_by_reservations"),
                        rs.getInt("sold"),
                        rs.getLong("sold_by_reservations")));
    }
}
