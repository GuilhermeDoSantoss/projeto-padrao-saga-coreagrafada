package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.time.Instant;
import java.util.UUID;

/** A reservation decision as persisted; price fields are {@code null} for a rejected decision. */
public record ReservationView(
        UUID reservationId,
        UUID orderId,
        UUID productId,
        int quantity,
        Long unitPriceCents,
        Long totalAmountCents,
        String currency,
        String status,
        String rejectionReason,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Instant releasedAt) {}
