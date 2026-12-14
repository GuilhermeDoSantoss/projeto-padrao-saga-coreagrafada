package io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import java.util.regex.Pattern;

/** Client-supplied {@code Idempotency-Key}: 8–128 characters from {@code [A-Za-z0-9_-]} (blueprint §13). */
public record IdempotencyKey(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{8,128}");

    public IdempotencyKey {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new DomainValidationException("Idempotency-Key must match [A-Za-z0-9_-]{8,128}");
        }
    }
}
