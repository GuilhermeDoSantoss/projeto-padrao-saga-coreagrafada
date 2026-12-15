package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

/** Definitive refusal reasons ({@code payments.denied} {@code reason}). A timeout is never one of them. */
public enum DenialReason {
    CARD_DECLINED,
    AMOUNT_LIMIT_EXCEEDED
}
