package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Acceptance of an order. {@code status} is always {@code PENDING}: the saga has only started. */
@Schema(description = "Order accepted and persisted locally; the saga continues asynchronously")
record CreateOrderResponse(
        UUID orderId,
        @Schema(example = "PENDING") String status,
        Instant createdAt) {}
