package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.regex.Pattern;

/** Demonstration customer id forwarded by Inventory ({@code [A-Za-z0-9._-]{3,64}}, no authentication in v1). */
public record CustomerId(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9._-]{3,64}");

    public CustomerId {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new DomainValidationException("customerId must match [A-Za-z0-9._-]{3,64}");
        }
    }
}
