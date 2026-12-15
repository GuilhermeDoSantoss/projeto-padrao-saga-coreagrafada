package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;

/**
 * Records {@code payments.authorized} and {@code payments.denied} in the transactional outbox (ADR-005), in the
 * transaction that stored the decision. Causation is the {@code inventory.reserved} event that requested the
 * payment. There is no event for {@code UNKNOWN}: a timeout never becomes a refusal (INV-09).
 */
public interface PaymentEventOutbox {

    void authorized(Payment payment);

    void denied(Payment payment);
}
