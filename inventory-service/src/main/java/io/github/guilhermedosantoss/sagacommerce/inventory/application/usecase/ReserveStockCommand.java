package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import java.util.Objects;

/**
 * Content of {@code orders.created} needed to decide a reservation.
 *
 * @param customerId forwarded to Payments in {@code inventory.reserved}; not interpreted by Inventory
 * @param paymentType forwarded to Payments in {@code inventory.reserved}; not interpreted by Inventory
 */
public record ReserveStockCommand(
        EventReceipt receipt,
        OrderId orderId,
        ProductId productId,
        int quantity,
        String customerId,
        String paymentType) {

    public ReserveStockCommand {
        Objects.requireNonNull(receipt, "receipt");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(paymentType, "paymentType");
    }
}
