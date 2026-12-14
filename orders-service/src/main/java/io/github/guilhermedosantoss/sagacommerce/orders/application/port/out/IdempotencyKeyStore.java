package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyRecord;
import java.time.Instant;
import java.util.Optional;

/** Durable idempotency keys of order creation (blueprint §13). */
public interface IdempotencyKeyStore {

    /** Returns the record of {@code key} unless it expired before {@code now}. */
    Optional<IdempotencyRecord> find(IdempotencyKey key, Instant now);

    /**
     * Claims the key inside the caller's transaction. An expired record with the same key is replaced.
     *
     * @throws IdempotencyKeyAlreadyClaimedException if another transaction holds a live claim
     */
    void claim(IdempotencyRecord record);

    /** Deletes up to {@code limit} records that expired before {@code now}; returns how many. */
    int purgeExpired(Instant now, int limit);
}
