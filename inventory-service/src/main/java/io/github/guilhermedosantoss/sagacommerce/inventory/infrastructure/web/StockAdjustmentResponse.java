package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AdjustStockResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The applied adjustment and the balances right after it (identical on an idempotent replay). */
@Schema(description = "Applied adjustment; the balances are those right after it")
record StockAdjustmentResponse(
        UUID adjustmentId,
        UUID productId,
        int delta,
        String reason,
        int available,
        int reserved,
        int sold,
        Instant createdAt) {

    static StockAdjustmentResponse of(AdjustStockResult result) {
        return new StockAdjustmentResponse(
                result.adjustmentId(),
                result.productId(),
                result.delta(),
                result.reason(),
                result.available(),
                result.reserved(),
                result.sold(),
                result.createdAt());
    }
}
