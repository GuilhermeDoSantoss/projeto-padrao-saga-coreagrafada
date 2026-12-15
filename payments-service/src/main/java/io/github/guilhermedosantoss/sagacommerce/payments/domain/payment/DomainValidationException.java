package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/** A value violates a business rule of the Payments domain. */
public class DomainValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DomainValidationException(String message) {
        super(message);
    }
}
