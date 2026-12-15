package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

/** The request body is larger than {@code saga.http.max-request-body}; answered with 413 (A-F6). */
final class RequestBodyTooLargeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    RequestBodyTooLargeException(long limitBytes) {
        super("Request body exceeds " + limitBytes + " bytes");
    }
}
