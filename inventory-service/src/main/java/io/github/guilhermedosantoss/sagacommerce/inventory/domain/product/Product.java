package io.github.guilhermedosantoss.sagacommerce.inventory.domain.product;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.time.Instant;
import java.util.Objects;

/**
 * Catalog entry. Inventory is the price authority of v1 (master prompt §2.6); the price is immutable in v1
 * (no endpoint changes it), so a reservation snapshot always matches the catalog at reservation time.
 */
public final class Product {

    private final ProductId id;
    private final ProductName name;
    private final Money unitPrice;
    private final boolean active;
    private final Instant createdAt;
    private final Instant updatedAt;

    private Product(
            ProductId id, ProductName name, Money unitPrice, boolean active, Instant createdAt, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.unitPrice = Objects.requireNonNull(unitPrice, "unitPrice");
        this.active = active;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (!unitPrice.isPositive()) {
            throw new DomainValidationException("unit price must be positive");
        }
        if (!Money.BRL.equals(unitPrice.currency())) {
            throw new DomainValidationException("only BRL prices are supported in v1");
        }
    }

    /** A new, active product. */
    public static Product create(ProductId id, ProductName name, Money unitPrice, Instant now) {
        return new Product(id, name, unitPrice, true, now, now);
    }

    /** Rebuilds a persisted product. */
    public static Product restore(
            ProductId id, ProductName name, Money unitPrice, boolean active, Instant createdAt, Instant updatedAt) {
        return new Product(id, name, unitPrice, active, createdAt, updatedAt);
    }

    public ProductId id() {
        return id;
    }

    public ProductName name() {
        return name;
    }

    public Money unitPrice() {
        return unitPrice;
    }

    public boolean isActive() {
        return active;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
