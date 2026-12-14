package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import java.util.UUID;

/** Payloads of the events Inventory produces (event-catalog §4.2, §4.3, §4.6; {@code contracts/events/<topic>/v1.schema.json}). */
final class OutgoingPayloads {

    private OutgoingPayloads() {}

    record InventoryReserved(
            UUID orderId,
            UUID reservationId,
            UUID productId,
            int quantity,
            long unitPriceCents,
            long totalAmountCents,
            String currency,
            String customerId,
            String paymentType) {}

    record InventoryInsufficientStock(
            UUID orderId, UUID reservationId, UUID productId, int requestedQuantity, String reason) {}

    record InventoryReleased(
            UUID orderId, UUID reservationId, UUID productId, int quantity, String releaseReason, UUID paymentId) {}
}
