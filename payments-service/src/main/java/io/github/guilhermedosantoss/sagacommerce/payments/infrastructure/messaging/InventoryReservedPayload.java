package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Payload of {@code inventory.reserved} v1 (event-catalog §4.2). Boxed fields detect missing values; {@link
 * #validate()} enforces the contract, including {@code totalAmountCents = unitPriceCents x quantity}: an
 * inconsistent amount is a contract violation and no payment is ever started for it.
 */
record InventoryReservedPayload(
        UUID orderId,
        UUID reservationId,
        UUID productId,
        Integer quantity,
        Long unitPriceCents,
        Long totalAmountCents,
        String currency,
        String customerId,
        String paymentType) {

    private static final Pattern CUSTOMER_ID = Pattern.compile("[A-Za-z0-9._-]{3,64}");
    private static final Set<String> PAYMENT_TYPES = Set.of("PIX", "CREDIT_CARD");

    void validate() {
        if (orderId == null || reservationId == null || productId == null) {
            throw new InvalidEventException("inventory.reserved requires orderId, reservationId and productId");
        }
        if (quantity == null || quantity < 1 || quantity > 100) {
            throw new InvalidEventException("inventory.reserved quantity must be between 1 and 100");
        }
        if (unitPriceCents == null || unitPriceCents <= 0 || totalAmountCents == null || totalAmountCents <= 0) {
            throw new InvalidEventException("inventory.reserved amounts must be positive");
        }
        long expected;
        try {
            expected = Math.multiplyExact(unitPriceCents, quantity.longValue());
        } catch (ArithmeticException overflow) {
            throw new InvalidEventException("inventory.reserved amount overflows");
        }
        if (expected != totalAmountCents) {
            throw new InvalidEventException("inventory.reserved totalAmountCents " + totalAmountCents
                    + " differs from unitPriceCents x quantity " + expected);
        }
        if (!"BRL".equals(currency)) {
            throw new InvalidEventException("inventory.reserved currency must be BRL in v1");
        }
        if (customerId == null || !CUSTOMER_ID.matcher(customerId).matches()) {
            throw new InvalidEventException("inventory.reserved customerId must match [A-Za-z0-9._-]{3,64}");
        }
        if (!PAYMENT_TYPES.contains(paymentType)) {
            throw new InvalidEventException("inventory.reserved paymentType is not PIX or CREDIT_CARD");
        }
    }
}
