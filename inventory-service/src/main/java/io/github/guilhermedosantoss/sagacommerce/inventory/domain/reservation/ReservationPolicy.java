package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockInvariantViolationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.util.Optional;

/**
 * Domain service that decides a reservation (blueprint §8.2). It must be called with the stock row already
 * locked, so the decision cannot be invalidated by a concurrent reservation before it is applied.
 */
public final class ReservationPolicy {

    /**
     * @param product the catalog entry, empty if the product does not exist
     * @param stock the locked balances of that product, empty only if the product does not exist
     */
    public ReservationDecision decide(Optional<Product> product, Optional<StockLevel> stock, int quantity) {
        if (quantity < 1) {
            throw new DomainValidationException("quantity must be positive");
        }
        if (product.isEmpty()) {
            return new ReservationDecision.Reject(RejectionReason.PRODUCT_NOT_FOUND);
        }
        if (!product.get().isActive()) {
            return new ReservationDecision.Reject(RejectionReason.PRODUCT_INACTIVE);
        }
        StockLevel balances = stock.orElseThrow(() ->
                new StockInvariantViolationException("product " + product.get().id() + " has no stock level"));
        return balances.canReserve(quantity)
                ? new ReservationDecision.Accept()
                : new ReservationDecision.Reject(RejectionReason.INSUFFICIENT_STOCK);
    }
}
