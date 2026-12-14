package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import java.util.Optional;

/** Catalog persistence. */
public interface ProductRepository {

    void add(Product product);

    Optional<Product> findById(ProductId id);
}
