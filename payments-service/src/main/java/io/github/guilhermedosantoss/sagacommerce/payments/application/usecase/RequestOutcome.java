package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.util.UUID;

/**
 * What {@code inventory.reserved} did: {@code APPLIED} (payment registered), {@code NO_OP} (same request again) or
 * {@code ANOMALY} (another reservation or amount for an order that already has a payment: nothing changes).
 */
public record RequestOutcome(String result, UUID paymentId, String status) {}
