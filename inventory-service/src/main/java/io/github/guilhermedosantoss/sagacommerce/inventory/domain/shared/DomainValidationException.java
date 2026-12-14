package io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared;

/** A value violates a business rule of the Inventory domain (HTTP 400, or a contract error on a consumer). */
public class DomainValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DomainValidationException(String message) {
        super(message);
    }
}
