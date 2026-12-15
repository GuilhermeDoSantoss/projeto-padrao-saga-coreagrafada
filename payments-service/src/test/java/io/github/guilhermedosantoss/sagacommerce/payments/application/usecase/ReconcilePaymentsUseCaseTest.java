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

    private final PaymentUseCasesTest.MutableClock clock =
            new PaymentUseCasesTest.MutableClock(Instant.parse("2026-12-15T10:00:00Z"));
    private final InMemoryPayments provider = new InMemoryPayments();
    private final FinalizedLog finalized = new FinalizedLog();
    private final AtomicLong ids = new AtomicLong();

    private ReconcilePaymentsUseCase reconcile(int limit) {
        return new ReconcilePaymentsUseCase(finalized, provider, clock, Duration.ofMinutes(1), WINDOW, limit);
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

    @Test
    void anUnansweredPaymentIsAskedAgainAndNothingAfterItIsSkipped() {
        ReconcilePaymentsUseCase reconcile = reconcile(200);
        PaymentId answered = authorized(clock.instant().minusSeconds(30));
        PaymentId unanswered = authorized(clock.instant().minusSeconds(20));
        PaymentId later = authorized(clock.instant().minusSeconds(10));
        provider.unavailableFor.add(unanswered.value().toString());

        assertThat(reconcile.run().checked()).isEqualTo(1);
        provider.unavailableFor.clear();
        assertThat(reconcile.run().checked()).isEqualTo(2);

        assertThat(provider.providerCalls)
                .containsExactly(
                        "status:" + answered.value(),
                        "status:" + unanswered.value(),
                        "status:" + unanswered.value(),
                        "status:" + later.value());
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
            rows.add(new FinalizedPayment(id, status, id.value().toString(), finalizedAt));
            rows.sort(ORDER);
            return id;
        }

        @Override
        public PaymentBacklog backlog(Instant now, Instant overdueBefore) {
            return new PaymentBacklog(0, 0, 0, 0);
        }

        @Override
        public List<FinalizedPayment> finalizedAfter(Instant afterFinalizedAt, PaymentId afterPaymentId, int limit) {
            return rows.stream()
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
