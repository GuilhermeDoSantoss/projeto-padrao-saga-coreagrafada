package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;

/** No payment for the order yet (HTTP 404): not reserved, rejected by Inventory, or not consumed yet. */
public final class PaymentNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PaymentNotFoundException(OrderId orderId) {
        super("no payment for order " + orderId);
    }
}
