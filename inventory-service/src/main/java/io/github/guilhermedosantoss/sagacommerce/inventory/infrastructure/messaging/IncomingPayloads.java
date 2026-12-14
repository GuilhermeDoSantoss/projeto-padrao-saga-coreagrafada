package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Payloads of the events Inventory consumes (event-catalog §4.1, §4.5, §4.7). Fields are boxed so a missing
 * field is detected; {@code validate()} enforces the contract and raises {@link InvalidEventException}, which
 * sends the record to the dead-letter topic without retry. Unknown fields are ignored (ADR-013).
 */
final class IncomingPayloads {

    private static final Pattern CUSTOMER_ID = Pattern.compile("[A-Za-z0-9._-]{3,64}");
    private static final Set<String> PAYMENT_TYPES = Set.of("PIX", "CREDIT_CARD");
    private static final Set<String> DENIAL_REASONS = Set.of("CARD_DECLINED", "AMOUNT_LIMIT_EXCEEDED");

    private IncomingPayloads() {}

    /** {@code orders.created} v1. */
    record OrdersCreated(UUID orderId, String customerId, UUID productId, Integer quantity, String paymentType) {

        void validate() {
            require(orderId, "orderId");
            require(productId, "productId");
            if (customerId == null || !CUSTOMER_ID.matcher(customerId).matches()) {
                throw new InvalidEventException("orders.created customerId must match [A-Za-z0-9._-]{3,64}");
            }
            if (quantity == null || quantity < 1 || quantity > 100) {
                throw new InvalidEventException("orders.created quantity must be between 1 and 100");
            }
            if (!PAYMENT_TYPES.contains(paymentType)) {
                // forwarded to Payments, which decides on it: an unknown value is a contract violation
                throw new InvalidEventException("orders.created paymentType is not PIX or CREDIT_CARD");
            }
        }
    }

    /** {@code orders.confirmed} v1. */
    record OrdersConfirmed(UUID orderId, UUID reservationId, UUID paymentId) {

        void validate() {
            require(orderId, "orderId");
            require(reservationId, "reservationId");
            require(paymentId, "paymentId");
        }
    }

    /** {@code payments.denied} v1. */
    record PaymentsDenied(
            UUID orderId, UUID paymentId, UUID reservationId, Long amountCents, String currency, String reason) {

        void validate() {
            require(orderId, "orderId");
            require(paymentId, "paymentId");
            require(reservationId, "reservationId");
            if (amountCents == null || amountCents <= 0) {
                throw new InvalidEventException("payments.denied amountCents must be positive");
            }
            if (!"BRL".equals(currency)) {
                throw new InvalidEventException("payments.denied currency must be BRL in v1");
            }
            if (!DENIAL_REASONS.contains(reason)) {
                // the reason is the decision that authorizes the compensation (event-catalog §8)
                throw new InvalidEventException("payments.denied reason is unknown: " + reason);
            }
        }
    }

    private static void require(UUID value, String field) {
        if (value == null) {
            throw new InvalidEventException(field + " is required");
        }
    }
}
