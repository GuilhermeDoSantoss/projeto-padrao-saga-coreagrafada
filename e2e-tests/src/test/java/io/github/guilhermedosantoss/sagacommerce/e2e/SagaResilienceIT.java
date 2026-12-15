package io.github.guilhermedosantoss.sagacommerce.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Failure and contention scenarios across the three services: the last unit under contention (E2E-09), a
 * payment whose answer is lost (E2E-10, approved and declined), a provider temporarily unavailable, and Payments
 * down while the saga is in flight (E2E-07). Fault injection uses the simulated provider's customer-id prefixes,
 * which only the demo profile enables (decision D11).
 */
class SagaResilienceIT extends SagaEndToEndTest {

    private static final Duration SAGA = Duration.ofSeconds(90);

    @Test
    void e2e09ConcurrentBuyersNeverOversellAndEachSagaEndsCoherently() throws Exception {
        UUID product = createProduct(3_000, 2);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<UUID>> placed = new ArrayList<>();
        try {
            for (int i = 0; i < 6; i++) {
                String customer = "demo-buyer-%03d".formatted(i);
                Callable<UUID> buy = () -> {
                    start.await();
                    return placeOrder(customer, product, 1, "PIX");
                };
                placed.add(pool.submit(buy));
            }
            start.countDown();
            List<UUID> orders = new ArrayList<>();
            for (Future<UUID> future : placed) {
                orders.add(future.get());
            }

            await().atMost(SAGA).untilAsserted(() -> {
                for (UUID order : orders) {
                    assertThat(orderRow(order).get("status")).isIn("CONFIRMED", "CANCELLED");
                }
            });
            long confirmed = orders.stream()
                    .filter(o -> "CONFIRMED".equals(orderRow(o).get("status")))
                    .count();
            assertThat(confirmed).as("exactly the available units are sold").isEqualTo(2);
            for (UUID order : orders) {
                if ("CANCELLED".equals(orderRow(order).get("status"))) {
                    assertThat(orderRow(order).get("cancellation_reason")).isEqualTo("INSUFFICIENT_STOCK");
                    assertThat(paymentCount(order)).isZero();
                }
            }
            awaitBalances(product, SAGA, 0, 0, 2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void e2e10LostApprovalStaysUnknownAndIsReconciledWithoutASecondCharge() {
        UUID product = createProduct(4_500, 3);

        UUID order = placeOrder("sim-timeout-e2e10", product, 1, "PIX");

        awaitOrderStatus(order, "CONFIRMED", SAGA);
        Map<String, Object> payment = paymentRow(order);
        assertThat(payment.get("status")).isEqualTo("AUTHORIZED");
        assertThat(attemptResults(uuid(payment.get("id"))))
                .as("the lost answer was UNKNOWN, never DENIED; the next attempt reconciled by status query")
                .containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:AUTHORIZED");
        assertThat(providerCharges(uuid(payment.get("id"))))
                .as("one charge at the provider")
                .isEqualTo(1);
        assertThat(orphanProviderCharges())
                .as("no charge under a key that is not a payment")
                .isZero();
        assertThat(counts(sagaEvents(order, 4))).doesNotContainKeys("payments.denied", "inventory.released");
        awaitBalances(product, SAGA, 2, 0, 1);
    }

    @Test
    void e2e10LostDeclineIsReconciledAndOnlyThenCompensated() {
        UUID product = createProduct(4_500, 3);

        UUID order = placeOrder("sim-timeout-decline-e2e10", product, 1, "PIX");

        awaitOrderStatus(order, "CANCELLED", SAGA);
        Map<String, Object> payment = paymentRow(order);
        assertThat(payment.get("status")).isEqualTo("DENIED");
        assertThat(attemptResults(uuid(payment.get("id")))).containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:DENIED");
        assertThat(orderRow(order).get("cancellation_reason")).isEqualTo("PAYMENT_DENIED");
        awaitBalances(product, SAGA, 3, 0, 0);
        assertThat(counts(sagaEvents(order, 4)))
                .containsEntry("payments.denied", 1)
                .containsEntry("inventory.released", 1)
                .doesNotContainKey("orders.confirmed");
    }

    @Test
    void unavailableProviderIsRetriedWithTheSameKeyUntilItAnswers() {
        UUID product = createProduct(4_500, 3);

        UUID order = placeOrder("sim-unavailable-e2e", product, 1, "PIX");

        awaitOrderStatus(order, "CONFIRMED", SAGA);
        UUID payment = uuid(paymentRow(order).get("id"));
        List<String> attempts = attemptResults(payment);
        assertThat(attempts).startsWith("AUTHORIZE:UNKNOWN").endsWith("RECONCILE:AUTHORIZED");
        assertThat(attempts).noneMatch(a -> a.endsWith(":DENIED"));
        assertThat(providerCharges(payment)).isEqualTo(1);
        assertThat(orphanProviderCharges()).isZero();
    }

    @Test
    void e2e07SagaResumesWhenPaymentsComesBack() {
        UUID product = createProduct(2_500, 4);
        ServiceProcess payments = stack.service("payments-service");
        payments.stop();
        UUID order;
        try {
            order = placeOrder("demo-customer-007", product, 1, "PIX");
            await().atMost(SAGA).until(() -> "RESERVED".equals(reservationStatus(order)));
            // the event Payments must consume is already on Kafka: only the stopped consumer holds the saga back
            await().atMost(SAGA).untilAsserted(() -> assertThat(outbox(inventoryDb(), order))
                    .containsExactly("inventory.reserved:SENT"));
            assertThat(counts(sagaEvents(order, 2))).containsEntry("inventory.reserved", 1);
            assertThat(paymentCount(order))
                    .as("no payment while Payments is down")
                    .isZero();
            assertThat(orderRow(order).get("status")).isEqualTo("PENDING");
        } finally {
            payments.start();
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }

        awaitOrderStatus(order, "CONFIRMED", SAGA);
        awaitBalances(product, SAGA, 3, 0, 1);
        assertThat(paymentCount(order)).isEqualTo(1);
    }

    private static List<String> attemptResults(UUID payment) {
        return rows(
                        paymentsDb(),
                        "SELECT operation, result FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number",
                        bytes(payment))
                .stream()
                .map(row -> row.get("operation") + ":" + row.get("result"))
                .toList();
    }

    private static long providerCharges(UUID payment) {
        return count(
                paymentsDb(),
                "SELECT COUNT(*) FROM sim_provider_transactions WHERE idempotency_key = ?",
                payment.toString());
    }
}
