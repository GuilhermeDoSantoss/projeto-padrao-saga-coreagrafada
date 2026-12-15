package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.util.UUID;

/** A product whose balances disagree with its reservations (INV-13): a defect, never a business situation. */
public record StockInvariantViolation(
        UUID productId, int reserved, long reservedByReservations, int sold, long soldByReservations) {}
