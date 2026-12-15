package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;

/**
 * Payment provider (ADR-009). Never called inside a database transaction. Both operations are idempotent per key.
 */
public interface PaymentProviderPort {

    /**
     * @return the definitive decision for the key (the first one, if the key was already processed)
     * @throws ProviderCallException if the outcome is unknown (timeout, unavailable, lost response)
     */
    PaymentDecision authorize(AuthorizationRequest request);

    /** @throws ProviderCallException if the provider cannot answer now */
    ProviderStatus status(String idempotencyKey);
}
