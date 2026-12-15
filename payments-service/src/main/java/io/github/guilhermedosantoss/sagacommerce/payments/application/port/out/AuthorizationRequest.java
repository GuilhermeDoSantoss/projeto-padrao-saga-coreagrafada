package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import java.util.Objects;

/**
 * @param idempotencyKey stable key of the payment: repeating it never creates a second charge
 */
public record AuthorizationRequest(
        String idempotencyKey, Money amount, PaymentType paymentType, CustomerId customerId) {

    public AuthorizationRequest {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(paymentType, "paymentType");
        Objects.requireNonNull(customerId, "customerId");
    }
}
