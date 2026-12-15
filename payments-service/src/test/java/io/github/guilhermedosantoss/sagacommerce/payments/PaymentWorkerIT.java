package io.github.guilhermedosantoss.sagacommerce.payments;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.AttemptFinish;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.AttemptResult;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ClaimedAttempt;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentAttemptTransactions;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentReconciliationReport;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ProcessPaymentsUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ReconcilePaymentsUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestPaymentCommand;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestPaymentUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;

/**
 * The worker against real MySQL with the scheduled worker switched off, so the test drives every step: concurrent
 * workers, a crash after the provider answered, and a worker fenced out after its lease expired.
 */
// worker off; the scheduled reconciliation pushed out so that only the test moves its checkpoint
@TestPropertySource(
        properties = {
            "saga.payments.worker.enabled=false",
            "saga.payments.reconciliation.interval=1h",
            // the test reads payments it has just finalized; production keeps 1 minute (A-F4)
            "saga.payments.reconciliation.settle-lag=0s"
        })
class PaymentWorkerIT extends PaymentsIntegrationTest {

    @Autowired
    private RequestPaymentUseCase requestPayment;

    @Autowired
    private ProcessPaymentsUseCase worker;

    @Autowired
    private PaymentAttemptTransactions transactions;

    @Autowired
    private PaymentProviderPort provider;

    @Autowired
    private ReconcilePaymentsUseCase reconcile;

    @Test
    void concurrentWorkersNeverProcessTheSamePaymentTwice() throws Exception {
        List<UUID> orders = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            orders.add(request("demo-customer-" + i));
        }
        ExecutorService threads = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> runs = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                String workerId = "worker-" + w;
                runs.add(threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    for (int cycle = 0; cycle < 5; cycle++) {
                        worker.runOnce(3, workerId, Duration.ofSeconds(30));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }

        for (UUID order : orders) {
            assertThat(paymentStatus(order)).isEqualTo("AUTHORIZED");
            UUID paymentId = paymentId(order);
            assertThat(count("SELECT COUNT(*) FROM payment_attempts WHERE payment_id = ?", bytes(paymentId)))
                    .isEqualTo(1);
            assertThat(providerRecords(paymentId)).isEqualTo(1);
            assertThat(outboxRows("payments.authorized", order)).isEqualTo(1);
        }
    }

    @Test
    void aCrashAfterTheProviderAnsweredIsReconciledWithoutASecondAuthorization() throws Exception {
        UUID order = request("demo-customer-crash");
        ClaimedAttempt attempt = transactions
                .claim(Instant.now(), 1, "doomed-worker", Duration.ofMillis(500))
                .getFirst();
        provider.authorize(attempt.request()); // the provider approved... and the worker died before finish()
        assertThat(paymentStatus(order)).isEqualTo("PROCESSING");

        Thread.sleep(700); // the lease expires
        assertThat(worker.runOnce(10, "rescuer", Duration.ofSeconds(30))).containsEntry(AttemptFinish.AUTHORIZED, 1);

        UUID paymentId = paymentId(order);
        assertThat(paymentStatus(order)).isEqualTo("AUTHORIZED");
        assertThat(providerRecords(paymentId)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT CONCAT(operation, ':', COALESCE(result, 'NONE')) FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number",
                        String.class,
                        bytes(paymentId)))
                .containsExactly("AUTHORIZE:NONE", "RECONCILE:AUTHORIZED");
    }

    @Test
    void aWorkerWhoseLeaseExpiredIsFencedOut() throws Exception {
        UUID order = request("demo-customer-fence");
        ClaimedAttempt stale = transactions
                .claim(Instant.now(), 1, "slow-worker", Duration.ofMillis(300))
                .getFirst();
        Thread.sleep(500);
        worker.runOnce(10, "fast-worker", Duration.ofSeconds(30)); // takes over and authorizes

        AttemptFinish late = transactions.finish(stale, new AttemptResult.Uncertain("late timeout"), Instant.now());
        AttemptFinish contradiction = transactions.finish(
                stale,
                new AttemptResult.Decided(new PaymentDecision.Declined(DenialReason.CARD_DECLINED)),
                Instant.now());

        assertThat(late).isEqualTo(AttemptFinish.FENCED);
        assertThat(contradiction)
                .as("a stale denial of an authorized payment is discarded and reported, never applied")
                .isEqualTo(AttemptFinish.CONTRADICTED);
        assertThat(paymentStatus(order)).isEqualTo("AUTHORIZED");
        assertThat(outboxRows("payments.authorized", order)).isEqualTo(1);
    }

    @Test
    void unknownPaymentsAreNotStarvedByAStreamOfNewOnes() {
        UUID stuck = request("demo-customer-starve");
        UUID stuckPayment = paymentId(stuck);
        jdbc.update("""
                UPDATE payments SET status = 'UNKNOWN', attempt_count = 1, last_error = 'timeout',
                       next_attempt_at = '2000-01-01 00:00:00' WHERE id = ?""", bytes(stuckPayment));
        List<UUID> fresh = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            fresh.add(request("demo-customer-fresh-" + i));
        }

        worker.runOnce(1, "fair-worker", Duration.ofSeconds(30));

        assertThat(paymentStatus(stuck))
                .as("the payment due first is reconciled first, whatever its status")
                .isEqualTo("AUTHORIZED");
        assertThat(fresh).allSatisfy(order -> assertThat(paymentStatus(order)).isEqualTo("PENDING"));
        worker.runOnce(10, "fair-worker", Duration.ofSeconds(30));
    }

    @Test
    void anAttemptWhoseLeaseRanOutIsNotSentToTheProvider() {
        UUID order = request("demo-customer-lease");
        UUID paymentId = paymentId(order);

        assertThat(worker.runOnce(1, "slow-worker", Duration.ofNanos(1000)))
                .containsExactlyEntriesOf(java.util.Map.of(AttemptFinish.LEASE_EXPIRED, 1));
        assertThat(paymentStatus(order)).isEqualTo("PROCESSING");
        assertThat(providerRecords(paymentId))
                .as("no provider call after the lease ran out")
                .isZero();

        assertThat(worker.runOnce(10, "next-worker", Duration.ofSeconds(30)))
                .containsEntry(AttemptFinish.AUTHORIZED, 1);
        assertThat(providerRecords(paymentId)).isEqualTo(1);
        assertThat(attemptResults(paymentId))
                .as("the skipped attempt is closed (FENCED), not left looking like it is still running")
                .containsExactly("AUTHORIZE:FENCED", "RECONCILE:AUTHORIZED");
    }

    @Test
    void theProviderRefusesAKeyReplayedWithAnotherAmount() throws Exception {
        UUID order = request("demo-customer-amount");
        ClaimedAttempt attempt = transactions
                .claim(Instant.now(), 1, "amount-worker", Duration.ofMillis(300))
                .getFirst();
        provider.authorize(attempt.request());
        AuthorizationRequest tampered = new AuthorizationRequest(
                attempt.request().idempotencyKey(),
                Money.brl(1),
                attempt.request().paymentType(),
                attempt.request().customerId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.authorize(tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("reused with amount");

        Thread.sleep(500);
        worker.runOnce(10, "rescuer", Duration.ofSeconds(30)); // the original amount reconciles normally
        assertThat(paymentStatus(order)).isEqualTo("AUTHORIZED");
    }

    @Test
    void reconciliationReportsBacklogAndDecisionsTheProviderDoesNotConfirmWithoutChangingThem() {
        UUID authorized = request("demo-customer-rec-a");
        UUID contradicted = request("demo-customer-rec-d");
        worker.runOnce(10, "rec-worker", Duration.ofSeconds(30));
        assertThat(paymentStatus(authorized)).isEqualTo("AUTHORIZED");
        UUID authorizedId = paymentId(authorized);
        UUID contradictedId = paymentId(contradicted);
        // the provider "loses" one charge, and claims the opposite decision for another
        jdbc.update("DELETE FROM sim_provider_transactions WHERE idempotency_key = ?", authorizedId.toString());
        jdbc.update(
                "UPDATE sim_provider_transactions SET outcome = 'DECLINED', decline_reason = 'CARD_DECLINED'"
                        + " WHERE idempotency_key = ?",
                contradictedId.toString());
        UUID unknown = request("demo-customer-rec-u");
        jdbc.update(
                "UPDATE payments SET status = 'UNKNOWN', attempt_count = 1, next_attempt_at = '2000-01-01',"
                        + " requires_manual_review = TRUE, last_error = 'timeout' WHERE order_id = ?",
                bytes(unknown));

        PaymentReconciliationReport report = reconcile.run();

        assertThat(report.mismatches())
                .extracting(m -> m.payment().paymentId().value())
                .contains(authorizedId, contradictedId);
        assertThat(report.mismatches().stream()
                        .filter(m -> m.payment().paymentId().value().equals(authorizedId)))
                .singleElement()
                .satisfies(m -> assertThat(m.providerAnswer()).contains("no charge"));
        assertThat(report.backlog().unknown()).isGreaterThanOrEqualTo(1);
        assertThat(report.backlog().manualReview()).isGreaterThanOrEqualTo(1);
        assertThat(report.backlog().overdue())
                .as("worker disabled in this test")
                .isGreaterThanOrEqualTo(1);
        assertThat(paymentStatus(authorized)).as("a mismatch changes nothing").isEqualTo("AUTHORIZED");
        assertThat(paymentStatus(unknown))
                .as("UNKNOWN is never turned into DENIED")
                .isEqualTo("UNKNOWN");
        PaymentReconciliationReport again = reconcile.run();
        assertThat(again.checked())
                .as("PEND-F5-01: a finalized payment is asked once (keyset checkpoint on MySQL)")
                .isZero();
        assertThat(again.mismatches())
                .as("a mismatch stays reported while inside the window")
                .extracting(m -> m.payment().paymentId().value())
                .contains(authorizedId, contradictedId);
        worker.runOnce(10, "rec-worker", Duration.ofSeconds(30)); // leave nothing due for the other tests
    }

    @Test
    void theDatabaseRefusesContradictoryPaymentStates() {
        UUID order = request("demo-customer-ck");
        UUID paymentId = paymentId(order);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.update("UPDATE payments SET status = 'DENIED' WHERE id = ?", bytes(paymentId)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_payments_denial_reason");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "UPDATE payments SET status = 'UNKNOWN', denial_reason = 'CARD_DECLINED' WHERE id = ?",
                        bytes(paymentId)))
                .hasMessageContaining("ck_payments_denial_reason");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.update("UPDATE payments SET status = 'PROCESSING' WHERE id = ?", bytes(paymentId)))
                .hasMessageContaining("ck_payments_processing_lease");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "UPDATE payments SET status = 'AUTHORIZED', finalized_at = NOW(6) WHERE id = ?",
                        bytes(paymentId)))
                .hasMessageContaining("ck_payments_authorized_reference");
    }

    private UUID request(String customer) {
        UUID order = UUID.randomUUID();
        requestPayment.execute(new RequestPaymentCommand(
                new EventReceipt("payments-service.inventory.reserved", UUID.randomUUID(), "inventory.reserved", order),
                new OrderId(order),
                new ReservationId(UUID.randomUUID()),
                new CustomerId(customer),
                Money.brl(5_000),
                PaymentType.PIX));
        return order;
    }

    private UUID paymentId(UUID order) {
        return uuid(jdbc.queryForObject("SELECT id FROM payments WHERE order_id = ?", byte[].class, bytes(order)));
    }
}
