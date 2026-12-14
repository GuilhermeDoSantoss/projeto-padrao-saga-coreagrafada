package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;

/** Another transaction stored an adjustment with the same key first; the caller answers with a replay. */
public final class AdjustmentKeyAlreadyClaimedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AdjustmentKeyAlreadyClaimedException(IdempotencyKey key, Throwable cause) {
        super("Idempotency-Key " + key.value() + " already used by another adjustment", cause);
    }
}
