package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.util.List;

/** Outcome of one reconciliation run of Payments. */
/**
 * @param unanswered finalized payments the provider has not answered yet; asked again on the next runs
 * @param expiredUnconfirmed payments that left the window in this run without any answer from the provider
 */
public record PaymentReconciliationReport(
        PaymentBacklog backlog,
        int checked,
        List<ProviderMismatch> mismatches,
        int unanswered,
        int expiredUnconfirmed) {

    public PaymentReconciliationReport {
        mismatches = List.copyOf(mismatches);
    }
}
