package io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.time.Instant;
import java.util.Objects;

/**
 * Durable association between an {@code Idempotency-Key} and the order it created.
 *
 * @param createdAt equals the order creation instant (same transaction), so a replay can rebuild the
 *     original response without reading the order
 */
public record IdempotencyRecord(
        IdempotencyKey key, RequestFingerprint fingerprint, OrderId orderId, Instant createdAt, Instant expiresAt) {

    public IdempotencyRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }
    }
}
