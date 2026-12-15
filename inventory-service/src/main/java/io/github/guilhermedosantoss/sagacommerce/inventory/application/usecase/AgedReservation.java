package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.time.Instant;
import java.util.UUID;

/** A reservation still {@code RESERVED} long after it was decided: the saga has not reached a payment outcome. */
public record AgedReservation(UUID reservationId, UUID orderId, UUID productId, int quantity, Instant createdAt) {}
