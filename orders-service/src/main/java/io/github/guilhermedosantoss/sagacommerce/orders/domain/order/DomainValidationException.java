package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** A value violates a business rule of the Orders domain (maps to HTTP 400 at the edge). */
public class DomainValidationException extends RuntimeException {

    public DomainValidationException(String message) {
        super(message);
    }
}
