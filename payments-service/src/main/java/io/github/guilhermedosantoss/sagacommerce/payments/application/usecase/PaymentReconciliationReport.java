package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.util.List;

/** Outcome of one reconciliation run of Payments. */
public record PaymentReconciliationReport(PaymentBacklog backlog, int checked, List<ProviderMismatch> mismatches) {

    public PaymentReconciliationReport {
        mismatches = List.copyOf(mismatches);
    }
}
