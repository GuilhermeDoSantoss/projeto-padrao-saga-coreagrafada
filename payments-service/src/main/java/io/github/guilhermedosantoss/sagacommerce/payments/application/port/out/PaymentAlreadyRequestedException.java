package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;

/**
 * {@code UNIQUE(payments.order_id)} rejected a second payment for the order (INV-05). Only a concurrent request
 * can cause it; the transaction rolls back and the retry finds the committed payment.
 */
public final class PaymentAlreadyRequestedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PaymentAlreadyRequestedException(OrderId orderId, Throwable cause) {
        super("order " + orderId + " already has a payment", cause);
    }
}
