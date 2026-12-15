package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import java.util.Objects;

/** Content of a validated {@code inventory.reserved}. */
public record RequestPaymentCommand(
        EventReceipt receipt,
        OrderId orderId,
        ReservationId reservationId,
        CustomerId customerId,
        Money amount,
        PaymentType paymentType) {

    public RequestPaymentCommand {
        Objects.requireNonNull(receipt, "receipt");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(paymentType, "paymentType");
    }
}
