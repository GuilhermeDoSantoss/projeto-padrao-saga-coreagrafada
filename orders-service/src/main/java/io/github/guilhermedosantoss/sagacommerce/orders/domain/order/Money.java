package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.util.Currency;
import java.util.Objects;

/**
 * Amount in minor units (cents) of an ISO-4217 currency; never floating point.
 *
 * @param amountCents non-negative amount in cents
 * @param currency currency of the amount
 */
public record Money(long amountCents, Currency currency) {

    public Money {
        Objects.requireNonNull(currency, "currency");
        if (amountCents < 0) {
            throw new DomainValidationException("amount must not be negative");
        }
    }

    public static Money of(long amountCents, String currencyCode) {
        if (currencyCode == null) {
            throw new DomainValidationException("currency is required");
        }
        try {
            return new Money(amountCents, Currency.getInstance(currencyCode));
        } catch (IllegalArgumentException ex) {
            throw new DomainValidationException("unknown currency: " + currencyCode);
        }
    }

    public boolean isPositive() {
        return amountCents > 0;
    }

    /** Multiplies without silent overflow. */
    public Money times(int factor) {
        return new Money(Math.multiplyExact(amountCents, factor), currency);
    }
}
