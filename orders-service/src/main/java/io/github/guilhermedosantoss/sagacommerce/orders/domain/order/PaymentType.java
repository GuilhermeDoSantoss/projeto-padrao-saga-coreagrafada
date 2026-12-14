package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

/** Payment methods accepted in v1 (BOLETO was removed by decision D5). */
public enum PaymentType {
    PIX,
    CREDIT_CARD;

    /** Parses the wire value, rejecting anything outside the v1 contract. */
    public static PaymentType parse(String value) {
        for (PaymentType type : values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        throw new DomainValidationException("paymentType must be one of PIX, CREDIT_CARD");
    }
}
