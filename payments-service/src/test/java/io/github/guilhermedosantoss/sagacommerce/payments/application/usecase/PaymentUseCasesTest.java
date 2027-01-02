package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentUseCasesTest {

    private static final Duration LEASE = Duration.ofSeconds(30);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
    private final InMemoryPayments store = new InMemoryPayments();
    private final AtomicLong sequence = new AtomicLong();
    private final UnknownRetryPolicy retry =
            new UnknownRetryPolicy(Duration.ofSeconds(5), Duration.ofMinutes(5), Duration.ofMinutes(30));
    private RequestPaymentUseCase request;
    private PaymentAttemptTransactions transactions;
    private ProcessPaymentsUseCase worker;

    @BeforeEach
    void setUp() {
        request = new RequestPaymentUseCase(
                store, store, () -> new UUID(0x0193_0000_0000_7000L, sequence.incrementAndGet()), clock);
        transactions = new PaymentAttemptTransactions(store, store, store, retry);
        worker = new ProcessPaymentsUseCase(transactions, store, clock);
    }

    @Test
    void eachAttemptRunsOnceInsideTheTracingPort() {
        java.util.List<String> traced = new java.util.ArrayList<>();
        io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentTracing recording =
                new io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentTracing() {
                    @Override
                    public <T> T inAttempt(
                            io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId paymentId,
                            int attemptNumber,
                            io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation
                                    operation,
                            java.util.function.Supplier<T> work) {
                        traced.add(attemptNumber + ":" + operation);
                        return work.get();
                    }
                };
        ProcessPaymentsUseCase tracedWorker = new ProcessPaymentsUseCase(
                transactions,
                store,
                clock,
                recording,
                io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderAnomalies.NONE);
        request.execute(command(UUID.randomUUID(), order(), 25_980));

        var summary = tracedWorker.runOnce(10, "worker-1", Duration.ofSeconds(30));

        assertThat(summary).containsEntry(AttemptFinish.AUTHORIZED, 1);
        assertThat(traced).containsExactly("1:AUTHORIZE");
        assertThat(store.providerCalls).hasSize(1);
    }

    @Test
    void aReservedOrderBecomesAPendingPaymentWithoutCallingTheProvider() {
        RequestOutcome outcome = request.execute(command(UUID.randomUUID(), order(), 25_980));

        assertThat(outcome.result()).isEqualTo("APPLIED");
        assertThat(outcome.status()).isEqualTo("PENDING");
        assertThat(store.providerCalls).isEmpty();
    }

    @Test
    void aRepeatedEventIsADuplicateAndTheSameFactWithAnotherIdIsANoOp() {
        OrderId order = order();
        RequestPaymentCommand first = command(UUID.randomUUID(), order, 25_980);
        request.execute(first);

        assertThatThrownBy(() -> request.execute(first)).isInstanceOf(DuplicateEventException.class);
        assertThat(request.execute(command(UUID.randomUUID(), order, 25_980)).result())
                .isEqualTo("NO_OP");
        assertThat(request.execute(command(UUID.randomUUID(), order, 1)).result())
                .isEqualTo("ANOMALY");
        assertThat(store.payments).hasSize(1);
    }

    @Test
    void anApprovalAuthorizesAndRecordsPaymentsAuthorizedOnce() {
        PaymentId id = requested();

        assertThat(worker.runOnce(10, "w1", LEASE)).isEqualTo(Map.of(AttemptFinish.AUTHORIZED, 1));
        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.events).singleElement().asString().startsWith("payments.authorized");
        assertThat(worker.runOnce(10, "w1", LEASE)).isEmpty(); // nothing left to claim
        assertThat(store.attemptLog).containsExactly("1:AUTHORIZE", "1:AUTHORIZED");
    }

    @Test
    void aFailureToStoreOneResultDoesNotHoldBackTheRestOfTheBatch() {
        PaymentId failing = requested();
        PaymentId healthy = requested();
        store.failingSaves.add(failing);

        assertThatThrownBy(() -> worker.runOnce(10, "w1", LEASE))
                .as("the failure is rethrown after the batch, never swallowed")
                .isInstanceOf(AttemptsFailedException.class)
                .hasRootCauseMessage("database unavailable while storing the result")
                .satisfies(ex -> assertThat(((AttemptsFailedException) ex).completed())
                        .as("and carries how the rest of the batch ended, so it is still reported")
                        .isEqualTo(Map.of(AttemptFinish.AUTHORIZED, 1)));
        assertThat(store.status(failing))
                .as("keeps its claim until the lease expires, then reconciles with the same key")
                .isEqualTo(PaymentStatus.PROCESSING);
        assertThat(store.status(healthy)).isEqualTo(PaymentStatus.AUTHORIZED);
    }

    /** PEND-AUD-01: an unclassified provider failure used to keep the payment PROCESSING, re-claimed every lease. */
    @Test
    void anUnexpectedProviderFailureIsUnknownFlaggedForReviewAndReconciledWithTheSameKey() {
        store.scriptedAuthorize.add(new IllegalStateException("provider bug"));
        PaymentId failing = requested();
        PaymentId healthy = requested();

        assertThat(worker.runOnce(10, "w1", LEASE))
                .as("the failure is an outcome of the attempt, and the rest of the batch goes on")
                .isEqualTo(Map.of(AttemptFinish.UNKNOWN, 1, AttemptFinish.AUTHORIZED, 1));
        Payment.Snapshot failed = store.payment(failing).snapshot();
        assertThat(failed.status())
                .as("the outcome is not known: never DENIED, never left PROCESSING")
                .isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(failed.requiresManualReview())
                .as("an unclassified failure needs a human at once")
                .isTrue();
        assertThat(failed.lastError())
                .as("A-F2: a code, never the exception (last_error is served by the API)")
                .startsWith("UNCLASSIFIED_PROVIDER_FAILURE")
                .doesNotContain("Exception")
                .doesNotContain("provider bug");
        assertThat(store.events).singleElement().asString().startsWith("payments.authorized");
        assertThat(worker.runOnce(10, "w1", LEASE))
                .as("backoff, not a retry every lease")
                .isEmpty();

        clock.advance(Duration.ofSeconds(5));
        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(failing)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.payment(failing).snapshot().requiresManualReview())
                .as("the decision resolves the review")
                .isFalse();
        assertThat(store.providerCalls)
                .as("the reconciliation asks the status of the same key before authorizing again")
                .containsExactly(
                        "authorize:" + failing.value(),
                        "authorize:" + healthy.value(),
                        "status:" + failing.value(),
                        "authorize:" + failing.value());
    }

    @Test
    void anUnexpectedFailureAfterTheProviderDecidedIsRecoveredWithoutASecondAuthorization() {
        store.scriptedAuthorize.add(new InMemoryPayments.FailedAfterDeciding(new PaymentDecision.Approved("sim-88")));
        PaymentId id = requested();

        worker.runOnce(10, "w1", LEASE);
        assertThat(store.status(id)).isEqualTo(PaymentStatus.UNKNOWN);
        clock.advance(Duration.ofSeconds(5));
        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.providerCalls)
                .as("one authorization only: the decision is recovered by the status query")
                .containsExactly("authorize:" + id.value(), "status:" + id.value());
        assertThat(store.events).singleElement().asString().startsWith("payments.authorized");
    }

    @Test
    void anAttemptWhoseLeaseRanOutBeforeTheCallIsClosedWithoutCallingTheProvider() {
        PaymentId id = requested();

        assertThat(worker.runOnce(10, "slow", Duration.ZERO)).isEqualTo(Map.of(AttemptFinish.LEASE_EXPIRED, 1));

        assertThat(store.providerCalls).isEmpty();
        assertThat(store.attemptLog)
                .as("the attempt row gets a result instead of looking like it is still running")
                .containsExactly("1:AUTHORIZE", "1:FENCED");
        assertThat(store.status(id)).isEqualTo(PaymentStatus.PROCESSING);
    }

    /** A-F3: a decision the provider recorded for another amount is never taken as this payment's decision. */
    @Test
    void aDecisionRecordedForAnotherAmountIsNeverAccepted() {
        store.scriptedAuthorize.add(new ProviderCallException("connect timed out"));
        PaymentId id = requested();
        worker.runOnce(10, "w1", LEASE);
        String key = id.value().toString();
        store.providerRecords.put(key, new PaymentDecision.Approved("sim-other"));
        store.providerAmounts.put(key, 999_999L);
        List<String> reported = new ArrayList<>();
        ProcessPaymentsUseCase monitored = new ProcessPaymentsUseCase(
                transactions,
                store,
                clock,
                io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentTracing.NONE,
                (payment, requested, recorded) -> reported.add(payment.value() + ":" + requested + ":" + recorded));

        clock.advance(Duration.ofSeconds(5));
        assertThat(monitored.runOnce(10, "w1", LEASE)).isEqualTo(Map.of(AttemptFinish.UNKNOWN, 1));

        assertThat(reported)
                .as("a person must learn which payment and which amounts")
                .containsExactly(key + ":25980:999999");

        Payment.Snapshot payment = store.payment(id).snapshot();
        assertThat(payment.status()).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(payment.requiresManualReview()).isTrue();
        assertThat(payment.lastError()).startsWith("PROVIDER_AMOUNT_MISMATCH");
        assertThat(store.events).as("never authorized for another amount").isEmpty();
        assertThat(store.providerCalls)
                .as("no new authorization either")
                .containsExactly("authorize:" + key, "status:" + key);
    }

    @Test
    void aDeclineDeniesAndRecordsPaymentsDenied() {
        store.scriptedAuthorize.add(new PaymentDecision.Declined(DenialReason.CARD_DECLINED));
        PaymentId id = requested();

        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.DENIED);
        assertThat(store.events).singleElement().asString().startsWith("payments.denied");
    }

    @Test
    void aTimeoutIsUnknownWithoutAnyEventAndIsRetriedAfterTheBackoff() {
        store.scriptedAuthorize.add(new ProviderCallException("connect timed out"));
        PaymentId id = requested();

        assertThat(worker.runOnce(10, "w1", LEASE)).isEqualTo(Map.of(AttemptFinish.UNKNOWN, 1));
        assertThat(store.status(id)).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(store.events).isEmpty();
        assertThat(worker.runOnce(10, "w1", LEASE))
                .as("not due before the backoff")
                .isEmpty();

        clock.advance(Duration.ofSeconds(5));
        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.providerCalls)
                .containsExactly("authorize:" + id.value(), "status:" + id.value(), "authorize:" + id.value());
    }

    @Test
    void aLostApprovalIsRecoveredByStatusQueryWithoutASecondAuthorization() {
        store.scriptedAuthorize.add(new InMemoryPayments.LostResponse(new PaymentDecision.Approved("sim-77")));
        PaymentId id = requested();
        worker.runOnce(10, "w1", LEASE);
        assertThat(store.status(id)).isEqualTo(PaymentStatus.UNKNOWN);

        clock.advance(Duration.ofSeconds(5));
        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.providerCalls).containsExactly("authorize:" + id.value(), "status:" + id.value());
        assertThat(store.events).hasSize(1);
    }

    @Test
    void aLostDeclineIsRecoveredAsADenial() {
        store.scriptedAuthorize.add(
                new InMemoryPayments.LostResponse(new PaymentDecision.Declined(DenialReason.CARD_DECLINED)));
        PaymentId id = requested();
        worker.runOnce(10, "w1", LEASE);

        clock.advance(Duration.ofSeconds(5));
        worker.runOnce(10, "w1", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.DENIED);
        assertThat(store.events).singleElement().asString().startsWith("payments.denied");
    }

    @Test
    void aCrashAfterTheProviderAnswerIsReconciledAfterTheLeaseExpires() {
        PaymentId id = requested();
        ClaimedAttempt attempt =
                transactions.claim(clock.instant(), 10, "w1", LEASE).getFirst();
        worker.callProvider(attempt); // the provider approved, then the worker died before finish()

        assertThat(worker.runOnce(10, "w2", LEASE)).as("lease still valid").isEmpty();
        clock.advance(LEASE.plusSeconds(1));
        worker.runOnce(10, "w2", LEASE);

        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.providerCalls).containsExactly("authorize:" + id.value(), "status:" + id.value());
    }

    @Test
    void aWorkerThatLostItsLeaseCannotOverwriteTheNextAttempt() {
        PaymentId id = requested();
        ClaimedAttempt stale =
                transactions.claim(clock.instant(), 10, "w1", LEASE).getFirst();
        clock.advance(LEASE.plusSeconds(1));
        worker.runOnce(10, "w2", LEASE); // takes over and authorizes

        AttemptFinish uncertain =
                transactions.finish(stale, new AttemptResult.Uncertain("late timeout"), clock.instant());
        AttemptFinish contradiction = transactions.finish(
                stale,
                new AttemptResult.Decided(new PaymentDecision.Declined(DenialReason.CARD_DECLINED)),
                clock.instant());

        assertThat(uncertain).isEqualTo(AttemptFinish.FENCED);
        assertThat(contradiction)
                .as("a stale denial of an authorized payment is reported, never applied")
                .isEqualTo(AttemptFinish.CONTRADICTED);
        assertThat(store.status(id)).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(store.events).hasSize(1);
    }

    @Test
    void aLongUnknownIsFlaggedForManualReviewButStaysUnknown() {
        PaymentId id = requested();
        for (int i = 0; i < 12; i++) {
            store.scriptedAuthorize.add(new ProviderCallException("provider unavailable"));
        }
        for (int i = 0; i < 12 && !store.payment(id).snapshot().requiresManualReview(); i++) {
            worker.runOnce(10, "w1", LEASE);
            clock.advance(Duration.ofMinutes(5));
        }

        assertThat(store.payment(id).snapshot().requiresManualReview()).isTrue();
        assertThat(store.status(id)).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(store.events).isEmpty();
    }

    @Test
    void retryDelaysGrowExponentiallyUpToTheCap() {
        assertThat(retry.delayAfter(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(retry.delayAfter(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(retry.delayAfter(7)).isEqualTo(Duration.ofSeconds(300));
        assertThat(retry.delayAfter(40)).isEqualTo(Duration.ofMinutes(5));
    }

    private PaymentId requested() {
        return new PaymentId(
                request.execute(command(UUID.randomUUID(), order(), 25_980)).paymentId());
    }

    private static RequestPaymentCommand command(UUID event, OrderId order, long amount) {
        return new RequestPaymentCommand(
                new EventReceipt("payments-service.inventory.reserved", event, "inventory.reserved", order.value()),
                order,
                new ReservationId(new UUID(7, order.value().getLeastSignificantBits())),
                new CustomerId("demo-customer-001"),
                Money.brl(amount),
                PaymentType.PIX);
    }

    private static OrderId order() {
        return new OrderId(UUID.randomUUID());
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
