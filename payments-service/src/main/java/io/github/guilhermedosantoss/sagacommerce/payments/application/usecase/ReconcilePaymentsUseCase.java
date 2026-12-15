package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Local reconciliation of Payments (ADR-014 §5), on top of the worker that already settles {@code UNKNOWN} payments
 * by status query (Phase 4):
 *
 * <ul>
 *   <li>counts what is not final or needs a person ({@link PaymentBacklog});
 *   <li>asks the provider, with the same idempotency key, about every payment finalized in the recent window and
 *       reports any final decision it does not confirm.
 * </ul>
 *
 * It never changes a payment: {@code UNKNOWN} is never turned into {@code DENIED} (INV-09), the manual review flag
 * does not decide anything, and a mismatch is a defect for a person, not a reason to compensate or to charge again.
 */
public final class ReconcilePaymentsUseCase {

    private final PaymentDiagnostics diagnostics;
    private final PaymentProviderPort provider;
    private final Clock clock;
    private final Duration overdueAfter;
    private final Duration checkWindow;
    private final int checkLimit;

    public ReconcilePaymentsUseCase(
            PaymentDiagnostics diagnostics,
            PaymentProviderPort provider,
            Clock clock,
            Duration overdueAfter,
            Duration checkWindow,
            int checkLimit) {
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.overdueAfter = Objects.requireNonNull(overdueAfter, "overdueAfter");
        this.checkWindow = Objects.requireNonNull(checkWindow, "checkWindow");
        if (checkLimit < 1) {
            throw new IllegalArgumentException("check-limit must be >= 1");
        }
        this.checkLimit = checkLimit;
    }

    public PaymentReconciliationReport run() {
        Instant now = clock.instant();
        PaymentBacklog backlog = diagnostics.backlog(now, now.minus(overdueAfter));
        List<FinalizedPayment> recent = diagnostics.finalizedSince(now.minus(checkWindow), checkLimit);
        List<ProviderMismatch> mismatches = new ArrayList<>();
        for (FinalizedPayment payment : recent) {
            String answer = providerAnswer(payment);
            if (answer != null) {
                mismatches.add(new ProviderMismatch(payment, answer));
            }
        }
        return new PaymentReconciliationReport(backlog, recent.size(), mismatches);
    }

    /** Null when the provider confirms the local decision; otherwise what it said. */
    private String providerAnswer(FinalizedPayment payment) {
        ProviderStatus status;
        try {
            status = provider.status(payment.providerIdempotencyKey());
        } catch (ProviderCallException unavailable) {
            return null; // no answer is not a contradiction; the next run asks again
        }
        return switch (status) {
            case ProviderStatus.NotFound notFound -> "no charge recorded for this key";
            case ProviderStatus.Found found -> {
                PaymentStatus providerSays = found.decision() instanceof PaymentDecision.Approved
                        ? PaymentStatus.AUTHORIZED
                        : PaymentStatus.DENIED;
                yield providerSays == payment.status() ? null : "provider says " + providerSays;
            }
        };
    }
}
