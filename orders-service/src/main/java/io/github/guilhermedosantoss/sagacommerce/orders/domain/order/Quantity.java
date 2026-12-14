package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Units of the single product of an order; v1 accepts 1 to 100. */
public record Quantity(int value) {

    public static final int MIN = 1;
    public static final int MAX = 100;

    public Quantity {
        if (value < MIN || value > MAX) {
            throw new DomainValidationException("quantity must be between " + MIN + " and " + MAX);
        }
    }
}
