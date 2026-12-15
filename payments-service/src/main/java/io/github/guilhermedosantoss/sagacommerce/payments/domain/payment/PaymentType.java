package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/** Payment method chosen on the order (BOLETO is out of v1, decision D5). */
public enum PaymentType {
    PIX,
    CREDIT_CARD
}
