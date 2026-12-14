package io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A stored stock adjustment: audit trail and idempotency record at the same time (blueprint §13). It keeps
 * the balances right after the adjustment, so a replay returns exactly the original response.
 */
public record AdjustmentRecord(
        UUID adjustmentId,
        IdempotencyKey key,
        RequestFingerprint fingerprint,
        UUID productId,
        int delta,
        String reason,
        int availableAfter,
        int reservedAfter,
        int soldAfter,
        Instant createdAt) {

    public AdjustmentRecord {
        Objects.requireNonNull(adjustmentId, "adjustmentId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
