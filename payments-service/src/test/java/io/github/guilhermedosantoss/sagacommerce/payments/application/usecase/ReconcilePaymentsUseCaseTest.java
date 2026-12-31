package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** PEND-F5-01: each finalized payment is checked against the provider once, page by page, without starving. */
class ReconcilePaymentsUseCaseTest {

    private static final Duration WINDOW = Duration.ofHours(1);
    private static final Duration BUDGET = Duration.ofSeconds(30);

    private final PaymentUseCasesTest.MutableClock clock =
            new PaymentUseCasesTest.MutableClock(Instant.parse("2026-12-15T10:00:00Z"));
    private final InMemoryPayments provider = new InMemoryPayments();
    private final FinalizedLog finalized = new FinalizedLog();
    private final AtomicLong ids = new AtomicLong();

    private ReconcilePaymentsUseCase reconcile(int limit) {
        return new ReconcilePaymentsUseCase(
                finalized, provider, clock, Duration.ofMinutes(1), WINDOW, limit, Duration.ZERO, BUDGET);
    }

    @Test
    void aPaymentAlreadyCheckedIsNotAskedAgainOnTheNextRun() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId first = authorized(clock.instant().minusSeconds(30));

        assertThat(reconcile.run().checked()).isEqualTo(1);
        clock.advance(Duration.ofMinutes(1));
        PaymentId second = authorized(clock.instant().minusSeconds(5));
        PaymentReconciliationReport report = reconcile.run();

        assertThat(report.checked()).isEqualTo(1);
        assertThat(provider.providerCalls)
                .as("one status query per finalized payment, not one per payment per run")
                .containsExactly("status:" + first.value(), "status:" + second.value());
    }

    @Test
    void aBacklogLargerThanTheLimitIsReadPageByPageWithoutStarvation() {
        ReconcilePaymentsUseCase reconcile = reconcile(2);
        List<PaymentId> payments = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            payments.add(authorized(clock.instant().minusSeconds(50 - i)));
        }

        int runs = 0;
        while (provider.providerCalls.size() < 5 && runs < 10) {
            reconcile.run();
            runs++;
        }

        assertThat(runs).as("ceil(5 / 2) runs").isEqualTo(3);
        assertThat(provider.providerCalls)
                .containsExactlyElementsOf(
                        payments.stream().map(id -> "status:" + id.value()).toList());
    }

    /** A-F4: a payment the provider does not answer is asked again later and does not hold back the others. */
    @Test
    void anUnansweredPaymentIsAskedAgainWithoutHoldingBackTheOthers() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId answered = authorized(clock.instant().minusSeconds(30));
        PaymentId unanswered = authorized(clock.instant().minusSeconds(20));
        PaymentId later = authorized(clock.instant().minusSeconds(10));
        provider.unavailableFor.add(unanswered.value().toString());

        PaymentReconciliationReport first = reconcile.run();
        assertThat(first.checked())
                .as("the payments after it are checked anyway")
                .isEqualTo(2);
        assertThat(first.unanswered()).isEqualTo(1);
        provider.unavailableFor.clear();
        PaymentReconciliationReport second = reconcile.run();

        assertThat(second.checked()).isEqualTo(1);
        assertThat(second.unanswered()).isZero();
        assertThat(provider.providerCalls)
                .containsExactly(
                        "status:" + answered.value(),
                        "status:" + unanswered.value(),
                        "status:" + later.value(),
                        "status:" + unanswered.value());
    }

    @Test
    void aPaymentThatNeverAnswersIsReportedAsUnconfirmedWhenItLeavesTheWindow() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId silent = authorized(clock.instant().minusSeconds(30));
        provider.unavailableFor.add(silent.value().toString());
        reconcile.run();

        clock.advance(WINDOW);
        PaymentReconciliationReport report = reconcile.run();

        assertThat(report.expiredUnconfirmed()).isEqualTo(1);
        assertThat(report.unanswered()).isZero();
    }

    /**
     * An unexpected failure of the provider client is "no answer", like a timeout: it must not end the run. Otherwise
     * the backlog gauges freeze at their last value (and their alerts go blind) for as long as that payment is asked.
     */
    @Test
    void anUnexpectedProviderFailureIsNoAnswerAndDoesNotEndTheRun() {
        PaymentId before = authorized(clock.instant().minusSeconds(30));
        PaymentId broken = authorized(clock.instant().minusSeconds(20));
        PaymentId after = authorized(clock.instant().minusSeconds(10));
        provider.brokenFor.add(broken.value().toString());
        ReconcilePaymentsUseCase reconcile = reconcile(200);

        PaymentReconciliationReport first = reconcile.run();
        PaymentReconciliationReport second = reconcile.run();

        assertThat(first.checked()).as("the payments around it are checked").isEqualTo(2);
        assertThat(first.unanswered()).isEqualTo(1);
        assertThat(first.mismatches()).as("no answer is not a contradiction").isEmpty();
        assertThat(second.unanswered()).as("asked again").isEqualTo(1);
        assertThat(provider.providerCalls)
                .contains("status:" + before.value(), "status:" + after.value())
                .filteredOn(("status:" + broken.value())::equals)
                .hasSize(2);
        clock.advance(WINDOW);
        assertThat(reconcile.run().expiredUnconfirmed())
                .as("it leaves the window reported, not silently")
                .isEqualTo(1);
    }

    /** Payments without an answer share the run with the new ones: they never use up its whole budget. */
    @Test
    void unansweredPaymentsDoNotKeepNewOnesFromBeingChecked() {
        ReconcilePaymentsUseCase reconcile = reconcile(4);
        for (int i = 0; i < 4; i++) {
            provider.unavailableFor.add(
                    authorized(clock.instant().minusSeconds(50 - i)).value().toString());
        }
        assertThat(reconcile.run().unanswered()).isEqualTo(4);

        authorized(clock.instant().minusSeconds(5));

        assertThat(reconcile.run().checked()).as("the new payment").isEqualTo(1);
    }

    /** The same for time: calls that end in a timeout leave at least half of the budget to the new payments. */
    @Test
    void timeoutsOfUnansweredPaymentsLeaveTimeForTheNewOnes() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        for (int i = 0; i < 30; i++) {
            provider.unavailableFor.add(
                    authorized(clock.instant().minusSeconds(100 - i)).value().toString());
        }
        assertThat(reconcile.run().unanswered()).isEqualTo(30);
        authorized(clock.instant().minusSeconds(5));
        provider.onStatus = () -> clock.advance(Duration.ofSeconds(2));

        assertThat(reconcile.run().checked()).as("the new payment").isEqualTo(1);
    }

    /** The scheduler (or its database) was down for longer than the window, after a run that had caught up. */
    @Test
    void paymentsThatLeaveTheWindowDuringAnOutageAreReportedEvenIfTheLastRunHadCaughtUp() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        assertThat(reconcile.run().checkLag()).isEqualTo(Duration.ZERO);
        authorized(clock.instant().plusSeconds(10)); // finalized after that run

        clock.advance(WINDOW.plusMinutes(5));
        PaymentReconciliationReport report = reconcile.run();

        assertThat(report.checked()).isZero();
        assertThat(report.skipped()).isPositive();
    }

    /** ... and a backlog that is still inside the window when the runs resume was not skipped. */
    @Test
    void aBacklogStillInsideTheWindowIsNotReportedAsSkipped() {
        ReconcilePaymentsUseCase reconcile = reconcile(2);
        authorized(clock.instant().minusSeconds(3000));
        authorized(clock.instant().minusSeconds(2999));
        PaymentId pending = authorized(clock.instant().minusSeconds(10));
        assertThat(reconcile.run().checkLag()).isPositive();

        clock.advance(Duration.ofMinutes(30)); // the checkpoint leaves the window, the pending payment does not
        PaymentReconciliationReport report = reconcile.run();

        assertThat(report.skipped()).isEqualTo(Duration.ZERO);
        assertThat(report.checked()).isEqualTo(1);
        assertThat(provider.providerCalls).contains("status:" + pending.value());
    }

    /** Payments finalized faster than they are checked are reported, first as a lag and then as skipped. */
    @Test
    void aCheckThatCannotKeepUpSaysHowFarBehindItIsAndWhatItSkipped() {
        ReconcilePaymentsUseCase reconcile = reconcile(2);
        for (int i = 0; i < 6; i++) {
            authorized(clock.instant().minusSeconds(60 - i * 10L)); // 60, 50, 40, 30, 20 and 10 seconds ago
        }

        PaymentReconciliationReport behind = reconcile.run();
        assertThat(behind.checkLag()).as("checked up to 50 s ago").isEqualTo(Duration.ofSeconds(50));
        assertThat(behind.skipped()).isEqualTo(Duration.ZERO);

        clock.advance(WINDOW); // nothing else ran meanwhile: the other four are out of the window
        PaymentReconciliationReport late = reconcile.run();
        assertThat(late.checked()).isZero();
        assertThat(late.skipped()).as("never silently").isEqualTo(Duration.ofSeconds(50));
        assertThat(late.checkLag()).isEqualTo(Duration.ZERO);

        clock.advance(WINDOW.multipliedBy(2));
        assertThat(reconcile.run().skipped())
                .as("an idle service is not a skipped backlog")
                .isEqualTo(Duration.ZERO);
    }

    /** A provider that only times out must not hold a run (and its scheduler thread) for limit x timeout. */
    @Test
    void aRunStopsAskingWhenItsTimeBudgetIsUsedAndTheNextOneContinues() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        for (int i = 0; i < 10; i++) {
            authorized(clock.instant().minusSeconds(100 - i));
        }
        provider.onStatus = () -> clock.advance(Duration.ofSeconds(10));

        PaymentReconciliationReport first = reconcile.run();
        PaymentReconciliationReport second = reconcile.run();

        assertThat(first.checked()).as("3 answers of 10 s in a budget of 30 s").isEqualTo(3);
        assertThat(first.checkLag()).isPositive();
        assertThat(second.checked()).isEqualTo(3);
        assertThat(provider.providerCalls).doesNotHaveDuplicates().hasSize(6);
    }

    /** A-F4: a payment whose deciding transaction committed after the checkpoint moved is still checked. */
    @Test
    void onlySettledPaymentsAreReadSoALateCommitIsNotPassedOver() {
        ReconcilePaymentsUseCase reconcile = new ReconcilePaymentsUseCase(
                finalized, provider, clock, Duration.ofMinutes(1), WINDOW, 200, Duration.ofMinutes(1), BUDGET);
        PaymentId settled = authorized(clock.instant().minusSeconds(90));
        PaymentId fresh = authorized(clock.instant().minusSeconds(30)); // inside the settle lag
        assertThat(reconcile.run().checked()).isEqualTo(1);
        // decided at t-75 s but committed only now: still after the checkpoint (t-90 s)
        PaymentId lateCommit = authorized(clock.instant().minusSeconds(75));

        clock.advance(Duration.ofMinutes(1));
        reconcile.run();

        assertThat(provider.providerCalls)
                .containsExactly(
                        "status:" + settled.value(), "status:" + lateCommit.value(), "status:" + fresh.value());
    }

    @Test
    void aMismatchStaysReportedWhileInsideTheWindowAndNothingIsChanged() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId lost = finalized.add(PaymentStatus.AUTHORIZED, clock.instant().minusSeconds(30), id());
        PaymentId contradicted = authorized(clock.instant().minusSeconds(20));
        provider.providerRecords.put(
                contradicted.value().toString(), new PaymentDecision.Declined(DenialReason.CARD_DECLINED));

        assertThat(reconcile.run().mismatches())
                .extracting(m -> m.payment().paymentId(), ProviderMismatch::providerAnswer)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(lost, "no charge recorded for this key"),
                        org.assertj.core.groups.Tuple.tuple(contradicted, "provider says DENIED"));
        clock.advance(Duration.ofMinutes(30));
        assertThat(reconcile.run().mismatches())
                .as("still visible (gauge and log) without asking the provider again")
                .hasSize(2);
        assertThat(provider.providerCalls).hasSize(2);

        clock.advance(Duration.ofMinutes(31));
        assertThat(reconcile.run().mismatches()).as("out of the window").isEmpty();
    }

    /** A-F3: the same decision for another amount is a mismatch too. */
    @Test
    void aDecisionRecordedForAnotherAmountIsReported() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId id = authorized(clock.instant().minusSeconds(20));
        provider.providerAmounts.put(id.value().toString(), 2_000L);

        assertThat(reconcile.run().mismatches()).singleElement().satisfies(m -> assertThat(m.providerAnswer())
                .isEqualTo("provider recorded 2000 cents, local 1000"));
    }

    @Test
    void aFreshInstanceRechecksTheLastWindowOnceAndNothingOlder() {
        PaymentId old = authorized(clock.instant().minus(Duration.ofHours(2)));
        PaymentId recent = authorized(clock.instant().minusSeconds(10));

        reconcile(200).run(); // e.g. after a restart: the checkpoint lives in memory

        assertThat(provider.providerCalls).containsExactly("status:" + recent.value());
        assertThat(provider.providerCalls).doesNotContain("status:" + old.value());
    }

    private PaymentId authorized(Instant finalizedAt) {
        PaymentId id = finalized.add(PaymentStatus.AUTHORIZED, finalizedAt, id());
        provider.providerRecords.put(id.value().toString(), new PaymentDecision.Approved("sim-" + id.value()));
        return id;
    }

    private PaymentId id() {
        return new PaymentId(new UUID(0x0193_0000_0000_7000L, ids.incrementAndGet()));
    }

    /** Finalized payments in (finalizedAt, id) order, as the MySQL adapter returns them. */
    private static final class FinalizedLog implements PaymentDiagnostics {

        private final List<FinalizedPayment> rows = new ArrayList<>();

        PaymentId add(PaymentStatus status, Instant finalizedAt, PaymentId id) {
            rows.add(new FinalizedPayment(
                    id, status, id.value().toString(), finalizedAt, InMemoryPayments.DEFAULT_AMOUNT));
            rows.sort(ORDER);
            return id;
        }

        @Override
        public PaymentBacklog backlog(Instant now, Instant overdueBefore) {
            return new PaymentBacklog(0, 0, 0, 0);
        }

        @Override
        public List<FinalizedPayment> finalizedAfter(
                Instant afterFinalizedAt, PaymentId afterPaymentId, Instant finalizedUntil, int limit) {
            return rows.stream()
                    .filter(p -> !p.finalizedAt().isAfter(finalizedUntil))
                    .filter(p -> p.finalizedAt().isAfter(afterFinalizedAt)
                            || (p.finalizedAt().equals(afterFinalizedAt)
                                    && (afterPaymentId == null
                                            || p.paymentId().value().compareTo(afterPaymentId.value()) > 0)))
                    .limit(limit)
                    .toList();
        }

        private static final Comparator<FinalizedPayment> ORDER = Comparator.comparing(FinalizedPayment::finalizedAt)
                .thenComparing(p -> p.paymentId().value());
    }
}
