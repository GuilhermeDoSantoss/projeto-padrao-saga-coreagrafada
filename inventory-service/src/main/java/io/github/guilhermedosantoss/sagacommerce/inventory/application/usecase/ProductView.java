package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.time.Instant;
import java.util.UUID;

/** A catalog entry with its balances. */
public record ProductView(
        UUID productId,
        String name,
        long unitPriceCents,
        String currency,
        boolean active,
        StockView stock,
        Instant createdAt,
        Instant updatedAt) {}
