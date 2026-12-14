package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;

/** A concurrent or earlier request already holds the idempotency key. */
public class IdempotencyKeyAlreadyClaimedException extends RuntimeException {

    public IdempotencyKeyAlreadyClaimedException(IdempotencyKey key, Throwable cause) {
        super("Idempotency-Key already claimed: " + key.value(), cause);
    }
}
