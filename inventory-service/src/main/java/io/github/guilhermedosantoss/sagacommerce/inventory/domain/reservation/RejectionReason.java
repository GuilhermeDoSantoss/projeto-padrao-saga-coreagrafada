package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

/** Why a reservation was rejected ({@code inventory.insufficient-stock} {@code reason}, event-catalog §4.3). */
public enum RejectionReason {
    INSUFFICIENT_STOCK,
    PRODUCT_NOT_FOUND,
    PRODUCT_INACTIVE
}
