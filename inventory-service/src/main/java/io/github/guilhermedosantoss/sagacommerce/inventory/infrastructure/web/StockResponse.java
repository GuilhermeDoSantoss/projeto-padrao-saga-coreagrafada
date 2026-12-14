package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** Balances of a product. */
@Schema(description = "available: can be reserved; reserved: held by pending orders; sold: confirmed sales")
record StockResponse(int available, int reserved, int sold, Instant updatedAt) {

    static StockResponse of(StockView view) {
        return new StockResponse(view.available(), view.reserved(), view.sold(), view.updatedAt());
    }
}
