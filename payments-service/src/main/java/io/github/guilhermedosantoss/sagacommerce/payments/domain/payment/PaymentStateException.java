package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/**
 * A transition that the payment state machine forbids, e.g. overwriting a definitive decision with the
 * opposite one. It can only come from a bug or a fenced-out worker, never from a legal sequence.
 */
public final class PaymentStateException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PaymentStateException(String message) {
        super(message);
    }
}
