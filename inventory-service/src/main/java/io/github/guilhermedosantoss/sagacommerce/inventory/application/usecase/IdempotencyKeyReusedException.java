package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;

/** The key was already used with another payload (HTTP 409 {@code IDEMPOTENCY_KEY_REUSED}, D6). */
public final class IdempotencyKeyReusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public IdempotencyKeyReusedException(IdempotencyKey key) {
        super("Idempotency-Key " + key.value() + " was already used with a different request");
    }
}
