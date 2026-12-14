package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Instant;

/** Balances of a product as persisted. */
public record StockView(int available, int reserved, int sold, Instant updatedAt) {

    public static StockView of(StockLevel stock) {
        return new StockView(stock.available(), stock.reserved(), stock.sold(), stock.updatedAt());
    }
}
