package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.util.regex.Pattern;

/**
 * Demonstration customer identifier (no authentication in v1): 3–64 characters from {@code
 * [A-Za-z0-9._-]}.
 */
public record CustomerId(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9._-]{3,64}");

    public CustomerId {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new DomainValidationException("customerId must match [A-Za-z0-9._-]{3,64}");
        }
    }
}
