package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A catalog entry with its current balances. */
@Schema(description = "Product and its balances (available + reserved + sold)")
record ProductResponse(
        UUID productId,
        String name,
        long unitPriceCents,
        @Schema(example = "BRL") String currency,
        boolean active,
        StockResponse stock,
        Instant createdAt,
        Instant updatedAt) {

    static ProductResponse of(ProductView view) {
        return new ProductResponse(
                view.productId(),
                view.name(),
                view.unitPriceCents(),
                view.currency(),
                view.active(),
                StockResponse.of(view.stock()),
                view.createdAt(),
                view.updatedAt());
    }
}
