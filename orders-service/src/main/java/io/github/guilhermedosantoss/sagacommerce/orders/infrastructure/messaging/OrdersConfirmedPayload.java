package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import java.util.UUID;

/** Payload of {@code orders.confirmed} v1 (event-catalog.md §4.2, contracts/events/orders.confirmed/v1.schema.json). */
record OrdersConfirmedPayload(UUID orderId, UUID reservationId, UUID paymentId) {}
