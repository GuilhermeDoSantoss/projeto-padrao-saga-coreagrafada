package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.AdjustmentRecord;
import java.time.Instant;
import java.util.UUID;

/**
 * An applied adjustment and the balances right after it.
 *
 * @param replayed true when the request repeated an earlier one and nothing was applied now
 */
public record AdjustStockResult(
        UUID adjustmentId,
        UUID productId,
        int delta,
        String reason,
        int available,
        int reserved,
        int sold,
        Instant createdAt,
        boolean replayed) {

    static AdjustStockResult of(AdjustmentRecord record, boolean replayed) {
        return new AdjustStockResult(
                record.adjustmentId(),
                record.productId(),
                record.delta(),
                record.reason(),
                record.availableAfter(),
                record.reservedAfter(),
                record.soldAfter(),
                record.createdAt(),
                replayed);
    }
}
