package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProductRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.util.Currency;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcProductRepository implements ProductRepository {

    private final JdbcClient jdbc;

    JdbcProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(Product product) {
        jdbc.sql("""
                        INSERT INTO products (id, name, unit_price_cents, currency, active, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(
                        product.id().value(),
                        product.name().value(),
                        product.unitPrice().amountCents(),
                        product.unitPrice().currency().getCurrencyCode(),
                        product.isActive(),
                        Sql.utc(product.createdAt()),
                        Sql.utc(product.updatedAt()))
                .update();
    }

    @Override
    public Optional<Product> findById(ProductId id) {
        return jdbc.sql("""
                        SELECT id, name, unit_price_cents, currency, active, created_at, updated_at
                          FROM products WHERE id = ?
                        """)
                .param(id.value())
                .query((rs, row) -> Product.restore(
                        new ProductId(Sql.uuid(rs, "id")),
                        new ProductName(rs.getString("name")),
                        new Money(rs.getLong("unit_price_cents"), Currency.getInstance(rs.getString("currency"))),
                        rs.getBoolean("active"),
                        Sql.instant(rs, "created_at"),
                        Sql.instant(rs, "updated_at")))
                .optional();
    }
}
