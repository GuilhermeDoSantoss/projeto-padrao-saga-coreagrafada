package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Why an order ended {@link OrderStatus#CANCELLED}. */
public enum CancellationReason {
    INSUFFICIENT_STOCK,
    PRODUCT_UNAVAILABLE,
    PAYMENT_DENIED;

    boolean isReservationRejection() {
        return this == INSUFFICIENT_STOCK || this == PRODUCT_UNAVAILABLE;
    }
}
