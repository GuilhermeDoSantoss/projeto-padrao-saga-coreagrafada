package io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency;

import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * SHA-256 (lowercase hex) of the canonical form {@code customerId|productId|quantity|paymentType}.
 *
 * <p>The canonical form uses already-validated value objects, so formatting differences in the JSON
 * body (field order, whitespace, UUID letter case) never change the fingerprint. {@code |} cannot
 * occur in any component.
 */
public record RequestFingerprint(String value) {

    private static final Pattern FORMAT = Pattern.compile("[0-9a-f]{64}");

    public RequestFingerprint {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("fingerprint must be 64 lowercase hex characters");
        }
    }

    public static RequestFingerprint of(
            CustomerId customerId, ProductId productId, Quantity quantity, PaymentType paymentType) {
        String canonical = String.join(
                "|",
                customerId.value(),
                productId.value().toString(),
                Integer.toString(quantity.value()),
                paymentType.name());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return new RequestFingerprint(HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is mandatory on every Java platform", ex);
        }
    }
}
