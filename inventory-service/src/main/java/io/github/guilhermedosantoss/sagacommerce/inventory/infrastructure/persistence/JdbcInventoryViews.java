package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryViews;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPage;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPageQuery;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductView;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationView;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockView;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read projections; plain reads without locks (a page may mix states of concurrent transactions). */
@Repository
class JdbcInventoryViews implements InventoryViews {

    private static final String PRODUCT_SELECT = """
            SELECT p.id, p.name, p.unit_price_cents, p.currency, p.active, p.created_at, p.updated_at,
                   s.available, s.reserved, s.sold, s.updated_at AS stock_updated_at
              FROM products p JOIN stock_levels s ON s.product_id = p.id
            """;

    private final JdbcClient jdbc;

    JdbcInventoryViews(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ProductView> findProduct(ProductId id) {
        return jdbc.sql(PRODUCT_SELECT + " WHERE p.id = ?")
                .param(id.value())
                .query((rs, row) -> product(rs))
                .optional();
    }

    @Override
    public ProductPage listProducts(ProductPageQuery query) {
        // the ORDER BY is built only from enum values, never from client text
        String column =
                switch (query.sort()) {
                    case NAME -> "p.name";
                    case CREATED_AT -> "p.created_at";
                };
        String direction = query.ascending() ? "ASC" : "DESC";
        List<ProductView> items = jdbc.sql(PRODUCT_SELECT + " ORDER BY " + column + " " + direction + ", p.id "
                        + direction + " LIMIT ? OFFSET ?")
                .params(query.perPage(), query.offset())
                .query((rs, row) -> product(rs))
                .list();
        long total = jdbc.sql("SELECT COUNT(*) FROM products").query(Long.class).single();
        return ProductPage.of(items, query, total);
    }

    @Override
    public Optional<ReservationView> findReservationByOrder(OrderId orderId) {
        return jdbc.sql("""
                        SELECT id, order_id, product_id, quantity, unit_price_cents, total_amount_cents, currency,
                               status, rejection_reason, created_at, updated_at, confirmed_at, released_at
                          FROM stock_reservations WHERE order_id = ?
                        """)
                .param(orderId.value())
                .query((rs, row) -> new ReservationView(
                        Sql.uuid(rs, "id"),
                        Sql.uuid(rs, "order_id"),
                        Sql.uuid(rs, "product_id"),
                        rs.getInt("quantity"),
                        Sql.nullableLong(rs, "unit_price_cents"),
                        Sql.nullableLong(rs, "total_amount_cents"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getString("rejection_reason"),
                        Sql.instant(rs, "created_at"),
                        Sql.instant(rs, "updated_at"),
                        Sql.instant(rs, "confirmed_at"),
                        Sql.instant(rs, "released_at")))
                .optional();
    }

    private static ProductView product(ResultSet rs) throws SQLException {
        return new ProductView(
                Sql.uuid(rs, "id"),
                rs.getString("name"),
                rs.getLong("unit_price_cents"),
                rs.getString("currency"),
                rs.getBoolean("active"),
                new StockView(
                        rs.getInt("available"),
                        rs.getInt("reserved"),
                        rs.getInt("sold"),
                        Sql.instant(rs, "stock_updated_at")),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "updated_at"));
    }
}
