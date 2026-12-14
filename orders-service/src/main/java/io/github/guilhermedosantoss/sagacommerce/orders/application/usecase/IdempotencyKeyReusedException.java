package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;

/** The idempotency key was already used with a different payload (HTTP 409, decision D6). */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(IdempotencyKey key) {
        super("Idempotency-Key " + key.value() + " was already used with a different request payload");
    }
}
