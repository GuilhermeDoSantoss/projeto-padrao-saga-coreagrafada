package io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared;

import java.util.Currency;
import java.util.Objects;

/**
 * Amount in minor units (cents) of an ISO-4217 currency; never floating point (event-catalog §1).
 *
 * @param amountCents non-negative amount in cents
 * @param currency currency of the amount
 */
public record Money(long amountCents, Currency currency) {

    /** The only currency of v1 ({@code CHECK currency = 'BRL'}). */
    public static final Currency BRL = Currency.getInstance("BRL");

    public Money {
        Objects.requireNonNull(currency, "currency");
        if (amountCents < 0) {
            throw new DomainValidationException("amount must not be negative");
        }
    }

    public static Money brl(long amountCents) {
        return new Money(amountCents, BRL);
    }

    public boolean isPositive() {
        return amountCents > 0;
    }

    /**
     * Multiplies without silent overflow.
     *
     * @throws DomainValidationException if the result does not fit in a {@code long}
     */
    public Money times(int factor) {
        try {
            return new Money(Math.multiplyExact(amountCents, factor), currency);
        } catch (ArithmeticException ex) {
            throw new DomainValidationException("amount overflow: " + amountCents + " x " + factor);
        }
    }
}
