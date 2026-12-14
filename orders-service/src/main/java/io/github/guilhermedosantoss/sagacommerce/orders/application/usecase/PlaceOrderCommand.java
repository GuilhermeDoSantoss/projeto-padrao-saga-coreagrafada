package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.RequestFingerprint;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import java.util.Objects;

/** Input of {@link PlaceOrderUseCase}; every field is already a validated value object. */
public record PlaceOrderCommand(
        IdempotencyKey idempotencyKey,
        CustomerId customerId,
        ProductId productId,
        Quantity quantity,
        PaymentType paymentType) {

    public PlaceOrderCommand {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(quantity, "quantity");
        Objects.requireNonNull(paymentType, "paymentType");
    }

    public RequestFingerprint fingerprint() {
        return RequestFingerprint.of(customerId, productId, quantity, paymentType);
    }
}
