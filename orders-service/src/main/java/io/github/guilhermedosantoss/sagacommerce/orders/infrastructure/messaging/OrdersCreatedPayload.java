package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import java.util.UUID;

/** Payload of {@code orders.created} v1 (event-catalog.md §4.1, contracts/events/orders.created/v1.schema.json). */
record OrdersCreatedPayload(UUID orderId, String customerId, UUID productId, int quantity, String paymentType) {}
