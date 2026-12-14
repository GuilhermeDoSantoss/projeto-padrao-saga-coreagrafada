package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.util.Optional;

/**
 * Balances persistence. {@link #lock} is the serialization point of every stock movement (ADR-007): it
 * waits for concurrent movements of the same product and fails with a lock timeout after 2 seconds.
 */
public interface StockLevelRepository {

    void add(StockLevel stockLevel);

    /** Reads and locks the balances of a product until the end of the transaction. */
    Optional<StockLevel> lock(ProductId productId);

    void update(StockLevel stockLevel);
}
