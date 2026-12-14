package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.AdjustmentRecord;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import java.util.Optional;

/** {@code stock_adjustments}: permanent audit trail whose {@code UNIQUE(idempotency_key)} makes retries safe. */
public interface StockAdjustmentStore {

    Optional<AdjustmentRecord> findByKey(IdempotencyKey key);

    /** @throws AdjustmentKeyAlreadyClaimedException if the key is already stored */
    void add(AdjustmentRecord record);
}
