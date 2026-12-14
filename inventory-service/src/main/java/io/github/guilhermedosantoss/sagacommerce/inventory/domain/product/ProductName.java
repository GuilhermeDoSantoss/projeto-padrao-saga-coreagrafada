package io.github.guilhermedosantoss.sagacommerce.inventory.domain.product;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;

/** Display name of a product: 1 to 120 characters after trimming ({@code varchar(120)}). */
public record ProductName(String value) {

    public static final int MAX_LENGTH = 120;

    public ProductName {
        if (value == null || value.isBlank()) {
            throw new DomainValidationException("product name is required");
        }
        value = value.strip();
        if (value.length() > MAX_LENGTH) {
            throw new DomainValidationException("product name must have at most " + MAX_LENGTH + " characters");
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new DomainValidationException("product name must not contain control characters");
        }
    }
}
