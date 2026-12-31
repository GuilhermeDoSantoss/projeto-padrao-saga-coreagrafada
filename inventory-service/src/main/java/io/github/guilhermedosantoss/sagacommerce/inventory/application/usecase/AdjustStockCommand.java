package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.RequestFingerprint;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import java.util.Objects;

/** Manual correction of the available balance ({@code POST /products/{id}/stock/adjustments}). */
public record AdjustStockCommand(IdempotencyKey key, ProductId productId, int delta, String reason) {

    public static final int MAX_REASON_LENGTH = 200;

    public AdjustStockCommand {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(productId, "productId");
        if (delta == 0) {
            throw new DomainValidationException("delta must not be zero");
        }
        if (reason == null || reason.isBlank()) {
            throw new DomainValidationException("reason is required");
        }
        reason = reason.strip();
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new DomainValidationException("reason must have at most " + MAX_REASON_LENGTH + " characters");
        }
        if (reason.chars().anyMatch(Character::isISOControl)) {
            throw new DomainValidationException("reason must not contain control characters");
        }
    }

    public RequestFingerprint fingerprint() {
        return RequestFingerprint.of(productId.value().toString(), Integer.toString(delta), reason);
    }
}
