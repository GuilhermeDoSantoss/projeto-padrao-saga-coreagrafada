package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

/**
 * A final local decision the provider does not confirm: it has no record of the charge, or it decided the opposite.
 * A defect to investigate by hand; the local state is never changed automatically.
 */
public record ProviderMismatch(FinalizedPayment payment, String providerAnswer) {}
