package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/**
 * What a claimed attempt must do with the provider. A first attempt authorizes; any later attempt first asks
 * the provider for the status of the same idempotency key, because the previous call may have been decided
 * without us seeing the answer. Only a {@code NOT_FOUND} answer allows authorizing again, with the same key.
 */
public enum ProviderOperation {
    AUTHORIZE,
    RECONCILE
}
