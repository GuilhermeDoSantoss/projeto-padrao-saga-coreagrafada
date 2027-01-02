package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;

/**
 * Answers of the provider that a person has to look at. Reporting one never changes a payment and must not throw: the
 * payment is already on its way to manual review.
 */
@FunctionalInterface
public interface ProviderAnomalies {

    /** For callers without monitoring (unit tests). */
    ProviderAnomalies NONE = (paymentId, requestedCents, recordedCents) -> {};

    /** The provider holds a decision for this payment's key, but for another amount (A-F3). */
    void amountMismatch(PaymentId paymentId, long requestedCents, long recordedCents);
}
