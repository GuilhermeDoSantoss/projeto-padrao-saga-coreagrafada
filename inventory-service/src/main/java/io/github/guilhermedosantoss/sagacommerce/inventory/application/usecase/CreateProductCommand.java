package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import java.util.Objects;

/** New catalog entry with its initial available balance. */
public record CreateProductCommand(ProductName name, long unitPriceCents, int initialQuantity) {

    public CreateProductCommand {
        Objects.requireNonNull(name, "name");
    }
}
