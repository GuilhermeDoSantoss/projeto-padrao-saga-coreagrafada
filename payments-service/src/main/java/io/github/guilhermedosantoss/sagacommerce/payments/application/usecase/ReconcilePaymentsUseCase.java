package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Local reconciliation of Payments (ADR-014 §5), on top of the worker that already settles {@code UNKNOWN} payments
 * by status query:
 *
 * <ul>
 *   <li>counts what is not final or needs a person ({@link PaymentBacklog});
 *   <li>asks the provider, with the same idempotency key, about each payment finalized since the last run and
 *       reports any final decision it does not confirm.
 * </ul>
 *
 * <p><strong>Incremental (PEND-F5-01).</strong> Each finalized payment is checked once: the run reads in {@code
 * (finalizedAt, paymentId)} order from a checkpoint kept in memory, at most {@code checkLimit} per run, and the
 * next run continues from where this one stopped, so a long backlog is never starved. The checkpoint stops before
 * the first payment the provider could not answer, so it is asked again. A provider decision is immutable, so
 * asking twice adds nothing. After a restart the checkpoint starts at {@code now - checkWindow}: the last window is
 * checked once more (safe, bounded), and nothing older than the window is checked, as before. A mismatch stays in
 * the report (and in the gauge) while its payment is inside the window.
 *
 * <p>It never changes a payment: {@code UNKNOWN} is never turned into {@code DENIED} (INV-09), the manual review flag
 * does not decide anything, and a mismatch is a defect for a person, not a reason to compensate or to charge again.
 */
public final class ReconcilePaymentsUseCase {

    private final PaymentDiagnostics diagnostics;
    private final PaymentProviderPort provider;
    private final Clock clock;
    private final Duration overdueAfter;
    private final Duration checkWindow;
    private final int checkLimit;
    private final Map<PaymentId, ProviderMismatch> openMismatches = new LinkedHashMap<>();
    private Instant checkedUpTo;
    private PaymentId lastChecked;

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

    /** One run; synchronized because the scheduler and an operator (or a test) may run it at the same time. */
    public synchronized PaymentReconciliationReport run() {
        Instant now = clock.instant();
        Instant windowStart = now.minus(checkWindow);
        PaymentBacklog backlog = diagnostics.backlog(now, now.minus(overdueAfter));
        if (checkedUpTo == null || checkedUpTo.isBefore(windowStart)) {
            checkedUpTo = windowStart; // first run, or a checkpoint older than the window: start at the window
            lastChecked = null;
        }
        int checked = 0;
        for (FinalizedPayment payment : diagnostics.finalizedAfter(checkedUpTo, lastChecked, checkLimit)) {
            Optional<String> answer = providerAnswer(payment);
            if (answer.isEmpty()) {
                break; // the provider did not answer: stop here and ask again on the next run
            }
            if (!answer.get().isEmpty()) {
                openMismatches.put(payment.paymentId(), new ProviderMismatch(payment, answer.get()));
            }
            checkedUpTo = payment.finalizedAt();
            lastChecked = payment.paymentId();
            checked++;
        }
        openMismatches.values().removeIf(m -> m.payment().finalizedAt().isBefore(windowStart));
        return new PaymentReconciliationReport(backlog, checked, new ArrayList<>(openMismatches.values()));
    }

    /** Empty when the provider did not answer; an empty string when it confirms; otherwise what it said. */
    private Optional<String> providerAnswer(FinalizedPayment payment) {
        ProviderStatus status;
        try {
            status = provider.status(payment.providerIdempotencyKey());
        } catch (ProviderCallException unavailable) {
            return Optional.empty(); // no answer is not a contradiction
        }
        return Optional.of(
                switch (status) {
                    case ProviderStatus.NotFound notFound -> "no charge recorded for this key";
                    case ProviderStatus.Found found -> {
                        PaymentStatus providerSays = found.decision() instanceof PaymentDecision.Approved
                                ? PaymentStatus.AUTHORIZED
                                : PaymentStatus.DENIED;
                        yield providerSays == payment.status() ? "" : "provider says " + providerSays;
                    }
                });
    }
}
