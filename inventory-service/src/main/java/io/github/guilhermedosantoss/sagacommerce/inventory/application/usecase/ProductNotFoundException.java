package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;

/** No product with this id (HTTP 404). */
public final class ProductNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProductNotFoundException(ProductId id) {
        super("product " + id + " not found");
    }
}
