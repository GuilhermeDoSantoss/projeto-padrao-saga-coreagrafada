package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
 * (finalizedAt, paymentId)} order from a checkpoint kept in memory, at most {@code checkLimit} per run and for no
 * longer than {@code checkBudget}, and the next run continues from where this one stopped. If payments are finalized
 * faster than they can be checked, the report says how far behind the checkpoint is and when payments left the window
 * unchecked: they are never skipped silently. Only payments finalized more than {@code settleLag} ago are read, so a
 * row whose deciding transaction commits late is not passed over. A payment the provider does not answer (a timeout or
 * any unexpected failure of the call) is kept apart and asked again on the next runs, which spend at most half of
 * their limit on it, until it leaves the window (reported as unconfirmed). A provider decision is immutable, so asking
 * twice adds nothing. After a restart the checkpoint starts at {@code now - checkWindow}: the last window is checked
 * once more (safe, bounded), and nothing older than the window is checked, as before. A mismatch stays in the report
 * (and in the gauge) while its payment is inside the window.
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
    private final Duration checkBudget;
    private Instant checkedUpTo;
    private PaymentId lastChecked;
    /** The last run stopped before the newest settled payment: there is a backlog after the checkpoint. */
    private boolean behind;

    public ReconcilePaymentsUseCase(
            PaymentDiagnostics diagnostics,
            PaymentProviderPort provider,
            Clock clock,
            Duration overdueAfter,
            Duration checkWindow,
            int checkLimit,
            Duration settleLag,
            Duration checkBudget) {
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.overdueAfter = Objects.requireNonNull(overdueAfter, "overdueAfter");
        this.checkWindow = Objects.requireNonNull(checkWindow, "checkWindow");
        if (checkLimit < 2) {
            throw new IllegalArgumentException("check-limit must be >= 2 (new and unanswered payments share it)");
        }
        this.checkBudget = Objects.requireNonNull(checkBudget, "checkBudget");
        if (checkBudget.isNegative() || checkBudget.isZero()) {
            throw new IllegalArgumentException("check-budget must be positive");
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
        Duration skipped = Duration.ZERO;
        if (checkedUpTo == null || checkedUpTo.isBefore(windowStart)) {
            // first run, or a checkpoint older than the window: start at the window. An old checkpoint is normal on an
            // idle service; it is a loss only if some payment was finalized between it and the window
            if (checkedUpTo != null && anyFinalizedBefore(windowStart)) {
                skipped = Duration.between(checkedUpTo, windowStart);
            }
            checkedUpTo = windowStart;
            lastChecked = null;
        }
        int checked = 0;
        int asked = 0;
        // first the payments the provider did not answer before, oldest first; one that still does not answer goes to
        // the end of the queue, and together they never take more than half of the run (calls and time) from the new
        // ones: a provider that only times out for a few keys must not stop the check of all the others
        Instant unansweredDeadline = now.plus(checkBudget.dividedBy(2));
        for (FinalizedPayment payment :
                unanswered.values().stream().limit(checkLimit / 2).toList()) {
            if (!clock.instant().isBefore(unansweredDeadline)) {
                break;
            }
            unanswered.remove(payment.paymentId());
            checked += check(payment) ? 1 : 0;
            asked++;
        }
        Instant deadline = now.plus(checkBudget);
        int remaining = checkLimit - asked;
        // one more than can be checked, only to know whether there is more
        List<FinalizedPayment> page = diagnostics.finalizedAfter(checkedUpTo, lastChecked, settledUntil, remaining + 1);
        behind = page.size() > remaining;
        for (FinalizedPayment payment : page.subList(0, Math.min(remaining, page.size()))) {
            if (!clock.instant().isBefore(deadline)) {
                behind = true;
                break;
            }
            checked += check(payment) ? 1 : 0;
            checkedUpTo = payment.finalizedAt();
            lastChecked = payment.paymentId();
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
                backlog,
                checked,
                new ArrayList<>(openMismatches.values()),
                unanswered.size(),
                expired,
                behind ? Duration.between(checkedUpTo, settledUntil) : Duration.ZERO,
                skipped);
    }

    /** Whether some payment after the checkpoint left the window before it was checked. */
    private boolean anyFinalizedBefore(Instant windowStart) {
        return !diagnostics
                .finalizedAfter(checkedUpTo, lastChecked, windowStart.minus(1, ChronoUnit.MICROS), 1)
                .isEmpty();
    }

    /** Asks the provider about one payment; without an answer it is asked again on a later run (A-F4). */
    private boolean check(FinalizedPayment payment) {
        Optional<String> answer = providerAnswer(payment);
        if (answer.isEmpty()) {
            unanswered.put(payment.paymentId(), payment);
            return false;
        }
        record(payment, answer.get());
        return true;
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
        } catch (RuntimeException noAnswer) {
            // no answer is not a contradiction. An unexpected failure counts as no answer too (the provider adapter
            // logs it): thrown from here, it would end every run at this payment and freeze the backlog gauges
            return Optional.empty();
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
