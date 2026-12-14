package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Balances on PostgreSQL. {@link #lock} issues {@code SELECT ... FOR UPDATE}: concurrent movements of the
 * same product queue on the row, and a wait longer than the connection's {@code lock_timeout} (2s) fails with
 * a retryable {@code CannotAcquireLockException} (ADR-007, ADR-014).
 */
@Repository
class JdbcStockLevelRepository implements StockLevelRepository {

    private final JdbcClient jdbc;

    JdbcStockLevelRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(StockLevel stock) {
        jdbc.sql("""
                        INSERT INTO stock_levels (product_id, available, reserved, sold, updated_at)
                        VALUES (?, ?, ?, ?, ?)
                        """)
                .params(
                        stock.productId().value(),
                        stock.available(),
                        stock.reserved(),
                        stock.sold(),
                        Sql.utc(stock.updatedAt()))
                .update();
    }

    @Override
    public Optional<StockLevel> lock(ProductId productId) {
        return jdbc.sql("""
                        SELECT product_id, available, reserved, sold, updated_at
                          FROM stock_levels WHERE product_id = ?
                           FOR UPDATE
                        """)
                .param(productId.value())
                .query((rs, row) -> StockLevel.restore(
                        new ProductId(Sql.uuid(rs, "product_id")),
                        rs.getInt("available"),
                        rs.getInt("reserved"),
                        rs.getInt("sold"),
                        Sql.instant(rs, "updated_at")))
                .optional();
    }

    @Override
    public void update(StockLevel stock) {
        int updated = jdbc.sql("""
                        UPDATE stock_levels SET available = ?, reserved = ?, sold = ?, updated_at = ?
                         WHERE product_id = ?
                        """)
                .params(
                        stock.available(),
                        stock.reserved(),
                        stock.sold(),
                        Sql.utc(stock.updatedAt()),
                        stock.productId().value())
                .update();
        if (updated != 1) {
            throw new IllegalStateException("stock level of " + stock.productId() + " not found");
        }
    }
}
