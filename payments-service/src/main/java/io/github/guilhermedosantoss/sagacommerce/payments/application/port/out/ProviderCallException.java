package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

/**
 * The provider call ended without a definitive answer. The provider may or may not have decided (a timeout can
 * hide an approval), so the payment becomes {@code UNKNOWN} and reconciles; it is never denied for this.
 */
public class ProviderCallException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProviderCallException(String message) {
        super(message);
    }

    public ProviderCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
