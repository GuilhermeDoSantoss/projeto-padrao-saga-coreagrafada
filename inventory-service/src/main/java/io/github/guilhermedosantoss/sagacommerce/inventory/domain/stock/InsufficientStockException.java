package io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;

/** A manual removal asks for more units than are available (HTTP 409 {@code INSUFFICIENT_AVAILABLE_STOCK}). */
public final class InsufficientStockException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InsufficientStockException(ProductId productId, int available, int requested) {
        super("product " + productId + " has " + available + " available units, " + requested + " requested");
    }
}
