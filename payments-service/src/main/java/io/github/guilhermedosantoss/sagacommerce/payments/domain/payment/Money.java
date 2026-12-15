package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.util.Currency;
import java.util.Objects;

/** Positive amount in cents of BRL, the only currency of v1; never floating point. */
public record Money(long amountCents, Currency currency) {

    public static final Currency BRL = Currency.getInstance("BRL");

    public Money {
        Objects.requireNonNull(currency, "currency");
        if (amountCents <= 0) {
            throw new DomainValidationException("a payment amount must be positive");
        }
        if (!BRL.equals(currency)) {
            throw new DomainValidationException("only BRL is supported in v1");
        }
    }

    public static Money brl(long amountCents) {
        return new Money(amountCents, BRL);
    }
}
