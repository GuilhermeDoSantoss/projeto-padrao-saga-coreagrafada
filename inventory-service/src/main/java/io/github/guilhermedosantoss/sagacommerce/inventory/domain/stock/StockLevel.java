package io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import java.time.Instant;
import java.util.Objects;

/**
 * Balances of one product (ADR-007). This is the row that is locked ({@code SELECT ... FOR UPDATE}) before
 * any movement, so every method runs serialized per product. Invariant INV-01: the three balances are never
 * negative; the database {@code CHECK} constraints are the last line of defence.
 *
 * <ul>
 *   <li>reserve q: {@code available -= q}, {@code reserved += q} (requires {@code available >= q})
 *   <li>confirm q: {@code reserved -= q}, {@code sold += q}
 *   <li>release q: {@code reserved -= q}, {@code available += q}
 *   <li>adjust d: {@code available += d} (requires {@code available + d >= 0})
 * </ul>
 */
public final class StockLevel {

    private final ProductId productId;
    private int available;
    private int reserved;
    private int sold;
    private Instant updatedAt;

    private StockLevel(ProductId productId, int available, int reserved, int sold, Instant updatedAt) {
        this.productId = Objects.requireNonNull(productId, "productId");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (available < 0 || reserved < 0 || sold < 0) {
            throw new StockInvariantViolationException("negative balance for product " + productId);
        }
        this.available = available;
        this.reserved = reserved;
        this.sold = sold;
    }

    /** Balances of a new product. */
    public static StockLevel initial(ProductId productId, int initialQuantity, Instant now) {
        if (initialQuantity < 0) {
            throw new DomainValidationException("initial quantity must not be negative");
        }
        return new StockLevel(productId, initialQuantity, 0, 0, now);
    }

    /** Rebuilds persisted balances. */
    public static StockLevel restore(ProductId productId, int available, int reserved, int sold, Instant updatedAt) {
        return new StockLevel(productId, available, reserved, sold, updatedAt);
    }

    public boolean canReserve(int quantity) {
        return positive(quantity) <= available;
    }

    /** @throws StockInvariantViolationException if fewer than {@code quantity} units are available */
    public void reserve(int quantity, Instant now) {
        positive(quantity);
        if (quantity > available) {
            throw new StockInvariantViolationException(
                    "cannot reserve " + quantity + " of " + available + " available units of " + productId);
        }
        available -= quantity;
        reserved = Math.addExact(reserved, quantity);
        updatedAt = now;
    }

    public void confirm(int quantity, Instant now) {
        takeFromReserved(quantity, "confirm");
        sold = Math.addExact(sold, quantity);
        updatedAt = now;
    }

    public void release(int quantity, Instant now) {
        takeFromReserved(quantity, "release");
        available = Math.addExact(available, quantity);
        updatedAt = now;
    }

    /**
     * Manual correction of the available balance; reserved and sold units are never touched.
     *
     * @throws InsufficientStockException if the removal is larger than the available balance
     */
    public void adjust(int delta, Instant now) {
        if (delta == 0) {
            throw new DomainValidationException("delta must not be zero");
        }
        long result = (long) available + delta;
        if (result < 0) {
            throw new InsufficientStockException(productId, available, -delta);
        }
        if (result > Integer.MAX_VALUE) {
            throw new DomainValidationException("available balance would overflow");
        }
        available = (int) result;
        updatedAt = now;
    }

    private void takeFromReserved(int quantity, String movement) {
        positive(quantity);
        if (quantity > reserved) {
            throw new StockInvariantViolationException("cannot " + movement + " " + quantity + " units of " + productId
                    + ": only " + reserved + " reserved (INV-13 broken)");
        }
        reserved -= quantity;
    }

    private static int positive(int quantity) {
        if (quantity < 1) {
            throw new DomainValidationException("quantity must be positive");
        }
        return quantity;
    }

    public ProductId productId() {
        return productId;
    }

    public int available() {
        return available;
    }

    public int reserved() {
        return reserved;
    }

    public int sold() {
        return sold;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
