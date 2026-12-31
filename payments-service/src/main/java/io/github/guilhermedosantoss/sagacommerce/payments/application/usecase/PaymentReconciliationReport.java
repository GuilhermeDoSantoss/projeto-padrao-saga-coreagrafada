package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import java.time.Duration;
import java.util.List;

/**
 * Outcome of one reconciliation run of Payments.
 *
 * @param unanswered finalized payments the provider has not answered yet; asked again on the next runs
 * @param expiredUnconfirmed payments that left the window in this run without any answer from the provider
 * @param checkLag how far the check is behind the newest settled payment; zero when it has caught up
 * @param skipped stretch of time that left the window in this run with payments nobody checked; normally zero
 */
public record PaymentReconciliationReport(
        PaymentBacklog backlog,
        int checked,
        List<ProviderMismatch> mismatches,
        int unanswered,
        int expiredUnconfirmed,
        Duration checkLag,
        Duration skipped) {

    public PaymentReconciliationReport {
        mismatches = List.copyOf(mismatches);
    }
}
