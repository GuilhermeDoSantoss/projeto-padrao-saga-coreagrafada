package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import java.util.Set;
import java.util.UUID;

/**
 * Payloads of the events Orders consumes (event-catalog §4.3, §4.4, §4.6, §4.7). Fields are boxed so a missing
 * field is detected; {@code validate()} enforces the contract and raises {@link InvalidEventException}, which
 * sends the record to the dead-letter topic without retry. Unknown fields are ignored (ADR-013).
 */
final class IncomingPayloads {

    private static final Set<String> PAYMENT_TYPES = Set.of("PIX", "CREDIT_CARD");
    private static final Set<String> DENIAL_REASONS = Set.of("CARD_DECLINED", "AMOUNT_LIMIT_EXCEEDED");
    private static final Set<String> REJECTION_REASONS =
            Set.of("INSUFFICIENT_STOCK", "PRODUCT_NOT_FOUND", "PRODUCT_INACTIVE");

    private IncomingPayloads() {}

    /** {@code inventory.insufficient-stock} v1. */
    record InsufficientStock(
            UUID orderId, UUID reservationId, UUID productId, Integer requestedQuantity, String reason) {

        void validate() {
            require(orderId, "orderId");
            require(reservationId, "reservationId");
            require(productId, "productId");
            requireQuantity(requestedQuantity, "inventory.insufficient-stock requestedQuantity");
            if (!REJECTION_REASONS.contains(reason)) {
                throw new InvalidEventException("inventory.insufficient-stock reason is unknown: " + reason);
            }
        }
    }

    /** {@code inventory.released} v1. */
    record StockReleased(
            UUID orderId, UUID reservationId, UUID productId, Integer quantity, String releaseReason, UUID paymentId) {

        void validate() {
            require(orderId, "orderId");
            require(reservationId, "reservationId");
            require(productId, "productId");
            require(paymentId, "paymentId");
            requireQuantity(quantity, "inventory.released quantity");
            if (!"PAYMENT_DENIED".equals(releaseReason)) {
                throw new InvalidEventException("inventory.released releaseReason must be PAYMENT_DENIED in v1");
            }
        }
    }

    /** {@code payments.authorized} v1. */
    record PaymentAuthorized(
            UUID orderId, UUID paymentId, UUID reservationId, Long amountCents, String currency, String paymentType) {

        void validate() {
            require(orderId, "orderId");
            require(paymentId, "paymentId");
            require(reservationId, "reservationId");
            amount(amountCents, currency, "payments.authorized");
            if (!PAYMENT_TYPES.contains(paymentType)) {
                throw new InvalidEventException("payments.authorized paymentType is not PIX or CREDIT_CARD");
            }
        }
    }

    /** {@code payments.denied} v1. */
    record PaymentDenied(
            UUID orderId, UUID paymentId, UUID reservationId, Long amountCents, String currency, String reason) {

        void validate() {
            require(orderId, "orderId");
            require(paymentId, "paymentId");
            require(reservationId, "reservationId");
            amount(amountCents, currency, "payments.denied");
            if (!DENIAL_REASONS.contains(reason)) {
                // only a definitive denial starts the cancellation (event-catalog §8)
                throw new InvalidEventException("payments.denied reason is unknown: " + reason);
            }
        }
    }

    private static void require(Object value, String field) {
        if (value == null) {
            throw new InvalidEventException(field + " is required");
        }
    }

    private static void requireQuantity(Integer value, String field) {
        if (value == null || value < 1 || value > 100) {
            throw new InvalidEventException(field + " must be between 1 and 100");
        }
    }

    private static void amount(Long amountCents, String currency, String eventType) {
        if (amountCents == null || amountCents <= 0) {
            throw new InvalidEventException(eventType + " amountCents must be positive");
        }
        if (!"BRL".equals(currency)) {
            throw new InvalidEventException(eventType + " currency must be BRL in v1");
        }
    }
}
