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
 * next run continues from where this one stopped, so a long backlog is never starved. Only payments finalized more
 * than {@code settleLag} ago are read, so a row whose deciding transaction commits late is not passed over. A payment
 * the provider does not answer is kept apart and asked again on the next runs, without holding back the others,
 * until it leaves the window (reported as unconfirmed). A provider decision is immutable, so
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
    private final Map<PaymentId, FinalizedPayment> unanswered = new LinkedHashMap<>();
    private final Duration settleLag;
    private Instant checkedUpTo;
    private PaymentId lastChecked;

    public ReconcilePaymentsUseCase(
            PaymentDiagnostics diagnostics,
            PaymentProviderPort provider,
            Clock clock,
            Duration overdueAfter,
            Duration checkWindow,
            int checkLimit,
            Duration settleLag) {
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.overdueAfter = Objects.requireNonNull(overdueAfter, "overdueAfter");
        this.checkWindow = Objects.requireNonNull(checkWindow, "checkWindow");
        if (checkLimit < 1) {
            throw new IllegalArgumentException("check-limit must be >= 1");
        }
        this.checkLimit = checkLimit;
        this.settleLag = Objects.requireNonNull(settleLag, "settleLag");
        if (settleLag.isNegative() || settleLag.compareTo(checkWindow) >= 0) {
            throw new IllegalArgumentException("settle-lag must be >= 0 and shorter than check-window");
        }
    }

    /** One run; synchronized because the scheduler and an operator (or a test) may run it at the same time. */
    public synchronized PaymentReconciliationReport run() {
        Instant now = clock.instant();
        Instant windowStart = now.minus(checkWindow);
        // finalized_at is taken before the deciding transaction commits: reading only rows older than the settle lag
        // keeps the checkpoint from passing a row that commits later (A-F4)
        Instant settledUntil = now.minus(settleLag);
        PaymentBacklog backlog = diagnostics.backlog(now, now.minus(overdueAfter));
        if (checkedUpTo == null || checkedUpTo.isBefore(windowStart)) {
            checkedUpTo = windowStart; // first run, or a checkpoint older than the window: start at the window
            lastChecked = null;
        }
        int checked = 0;
        int budget = checkLimit;
        // first the payments the provider did not answer before; an answer removes them, the window drops them
        for (var it = unanswered.values().iterator(); it.hasNext() && budget > 0; budget--) {
            FinalizedPayment payment = it.next();
            Optional<String> answer = providerAnswer(payment);
            if (answer.isPresent()) {
                it.remove();
                record(payment, answer.get());
                checked++;
            }
        }
        if (budget > 0) {
            for (FinalizedPayment payment :
                    diagnostics.finalizedAfter(checkedUpTo, lastChecked, settledUntil, budget)) {
                Optional<String> answer = providerAnswer(payment);
                if (answer.isEmpty()) {
                    unanswered.put(payment.paymentId(), payment); // asked again next run; the rest goes on (A-F4)
                } else {
                    record(payment, answer.get());
                    checked++;
                }
                checkedUpTo = payment.finalizedAt();
                lastChecked = payment.paymentId();
            }
        }
        openMismatches.values().removeIf(m -> m.payment().finalizedAt().isBefore(windowStart));
        int expired = 0;
        for (var it = unanswered.values().iterator(); it.hasNext(); ) {
            if (it.next().finalizedAt().isBefore(windowStart)) {
                it.remove();
                expired++;
            }
        }
        return new PaymentReconciliationReport(
                backlog, checked, new ArrayList<>(openMismatches.values()), unanswered.size(), expired);
    }

    private void record(FinalizedPayment payment, String answer) {
        if (!answer.isEmpty()) {
            openMismatches.put(payment.paymentId(), new ProviderMismatch(payment, answer));
        }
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
                        if (providerSays != payment.status()) {
                            yield "provider says " + providerSays;
                        }
                        yield found.amountCents() == payment.amountCents()
                                ? ""
                                : "provider recorded " + found.amountCents() + " cents, local " + payment.amountCents();
                    }
                });
    }
}
