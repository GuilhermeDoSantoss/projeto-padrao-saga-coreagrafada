package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ReservationAlreadyExistsException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ConfirmStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReleaseStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationEventCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationOutcome;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ADR-007 evidence: real concurrent transactions on PostgreSQL (no mocks for locking or isolation). Every
 * scenario starts its threads together behind a latch, so the transactions genuinely overlap.
 */
class StockConcurrencyIT extends InventoryIntegrationTest {

    private static final String RESERVE = "inventory-service.orders.created";

    @Autowired
    private ReserveStockUseCase reserveStock;

    @Autowired
    private ConfirmStockReservationUseCase confirm;

    @Autowired
    private ReleaseStockReservationUseCase release;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final ExecutorService threads = Executors.newFixedThreadPool(16);

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    @Test
    void theLastUnitIsReservedExactlyOnceUnderContention() throws Exception {
        UUID product = createProduct("Last unit", 10_000, 1);
        List<Callable<ReservationOutcome>> buyers = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            UUID order = UUID.randomUUID();
            buyers.add(() -> reserveStock.execute(command(UUID.randomUUID(), order, product, 1)));
        }

        List<ReservationOutcome> outcomes = runTogether(buyers);

        assertThat(outcomes)
                .filteredOn(o -> o.status().name().equals("RESERVED"))
                .hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> o.status().name().equals("REJECTED"))
                .hasSize(11);
        assertThat(balances(product)).containsExactly(0, 1, 0);
        assertThat(outboxCount("inventory.reserved", product)).isEqualTo(1);
        assertReservedMatchesReservations(product);
    }

    @Test
    void manyBuyersNeverOversellAScarceProduct() throws Exception {
        UUID product = createProduct("Scarce", 10_000, 5);
        List<Callable<ReservationOutcome>> buyers = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            UUID order = UUID.randomUUID();
            int quantity = 1 + i % 2;
            UUID event = UUID.randomUUID();
            buyers.add(
                    () -> retryingLockTimeouts(() -> reserveStock.execute(command(event, order, product, quantity))));
        }

        List<ReservationOutcome> outcomes = runTogether(buyers);

        List<Integer> stock = balances(product);
        assertThat(stock.get(0)).isGreaterThanOrEqualTo(0);
        assertThat(stock.get(0) + stock.get(1)).isEqualTo(5);
        assertThat(stock.get(0))
                .as("at most one unit can be left, when only 2-unit buyers remain")
                .isLessThanOrEqualTo(1);
        assertThat(outcomes).allSatisfy(o -> assertThat(o.result()).isEqualTo(TransitionResult.APPLIED));
        assertReservedMatchesReservations(product);
    }

    @Test
    void concurrentDeliveriesOfTheSameEventProduceOneEffect() throws Exception {
        // regression of finding I1 of the reference: deduplication must hold under concurrency
        UUID product = createProduct("Duplicate target", 10_000, 10);
        UUID order = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<Callable<Object>> deliveries = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            deliveries.add(() -> {
                try {
                    return reserveStock.execute(command(event, order, product, 3));
                } catch (DuplicateEventException duplicate) {
                    return duplicate;
                }
            });
        }

        List<Object> results = runTogether(deliveries);

        assertThat(results).filteredOn(ReservationOutcome.class::isInstance).hasSize(1);
        assertThat(results)
                .filteredOn(DuplicateEventException.class::isInstance)
                .hasSize(7);
        assertThat(reservationCount(order)).isEqualTo(1);
        assertThat(balances(product)).containsExactly(7, 3, 0);
        assertThat(outboxCount("inventory.reserved", product)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM processed_messages WHERE consumer_name = ? AND event_id = ?",
                        Integer.class,
                        RESERVE,
                        event))
                .isEqualTo(1);
    }

    @Test
    void differentEventsForTheSameOrderTakeOneDecisionEvenWithoutARowToLock() throws Exception {
        // unknown product: nothing to lock, UNIQUE(order_id) is the barrier; the loser is retried like the
        // error handler would do and ends as NO_OP
        UUID unknownProduct = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        List<Callable<TransitionResult>> deliveries = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            deliveries.add(() -> reserveWithRetry(order, unknownProduct));
        }

        List<TransitionResult> results = runTogether(deliveries);

        assertThat(results).containsOnlyOnce(TransitionResult.APPLIED);
        assertThat(results).filteredOn(TransitionResult.NO_OP::equals).hasSize(7);
        assertThat(reservationCount(order)).isEqualTo(1);
        assertThat(reservationStatus(order)).isEqualTo("REJECTED");
    }

    @Test
    void confirmationAndCompensationRacingOnOneReservationApplyExactlyOne() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID product = createProduct("Race " + round, 10_000, 2);
            UUID order = UUID.randomUUID();
            ReservationOutcome reserved = reserveStock.execute(command(UUID.randomUUID(), order, product, 2));
            ReservationId reservation = new ReservationId(reserved.reservationId());

            ReservationEventCommand confirmation = eventCommand("orders.confirmed", order, reservation);
            ReservationEventCommand denial = eventCommand("payments.denied", order, reservation);
            List<ReservationOutcome> outcomes = runTogether(List.of(
                    () -> retryingLockTimeouts(() -> confirm.execute(confirmation)),
                    () -> retryingLockTimeouts(() -> release.execute(denial))));

            assertThat(outcomes)
                    .extracting(ReservationOutcome::result)
                    .containsExactlyInAnyOrder(TransitionResult.APPLIED, TransitionResult.ANOMALY);
            List<Integer> stock = balances(product);
            assertThat(stock).isIn(List.of(0, 0, 2), List.of(2, 0, 0));
            String status = reservationStatus(order);
            assertThat(status).isIn("CONFIRMED", "RELEASED");
            assertThat(outboxCount("inventory.released", product)).isEqualTo(status.equals("RELEASED") ? 1 : 0);
        }
    }

    @Test
    void aMovementWaitingLongerThanTheLockTimeoutFailsAsRetryableAndLeavesNoTrace() throws Exception {
        UUID product = createProduct("Locked", 10_000, 3);
        UUID order = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        Future<?> holder = threads.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT * FROM stock_levels WHERE product_id = ? FOR UPDATE", product);
            locked.countDown();
            awaitLatch(releaseLock);
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        assertThatThrownBy(() -> reserveStock.execute(command(event, order, product, 1)))
                .isInstanceOf(CannotAcquireLockException.class);
        long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        releaseLock.countDown();
        holder.get(10, TimeUnit.SECONDS);
        assertThat(waitedMillis).as("lock_timeout = 2s").isBetween(1_500L, 6_000L);
        assertThat(inboxOutcome(RESERVE, event))
                .as("inbox insert rolled back with the effect")
                .isNull();
        assertThat(reservationCount(order)).isZero();
        // the retry (as done by the error handler) succeeds once the lock is free
        assertThat(reserveStock.execute(command(event, order, product, 1)).result())
                .isEqualTo(TransitionResult.APPLIED);
        assertThat(balances(product)).containsExactly(2, 1, 0);
    }

    /**
     * Retries a lock timeout the way the consumer error handler would (same event, so the inbox still protects
     * it). It only matters on a very slow runner: the assertions are about the final state, not about timing.
     */
    private static <T> T retryingLockTimeouts(Callable<T> task) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return task.call();
            } catch (CannotAcquireLockException lockTimeout) {
                if (attempt == 5) {
                    throw lockTimeout;
                }
            }
        }
    }

    private TransitionResult reserveWithRetry(UUID order, UUID product) {
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                return reserveStock
                        .execute(command(UUID.randomUUID(), order, product, 1))
                        .result();
            } catch (ReservationAlreadyExistsException lostRace) {
                // technical error: the error handler redelivers the record
            }
        }
        throw new AssertionError("no decision after 5 attempts");
    }

    private void assertReservedMatchesReservations(UUID product) {
        // INV-13: reserved = sum of RESERVED quantities
        Integer reservedByReservations = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM stock_reservations WHERE product_id = ? AND status = 'RESERVED'",
                Integer.class,
                product);
        assertThat(balances(product).get(1)).isEqualTo(reservedByReservations);
    }

    private int outboxCount(String eventType, UUID product) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND payload -> 'payload' ->> 'productId' = ?",
                Integer.class,
                eventType,
                product.toString());
    }

    private static ReserveStockCommand command(UUID event, UUID order, UUID product, int quantity) {
        return new ReserveStockCommand(
                new EventReceipt(RESERVE, event, "orders.created", order),
                new OrderId(order),
                new ProductId(product),
                quantity,
                "demo-customer-001",
                "PIX");
    }

    private static ReservationEventCommand eventCommand(String type, UUID order, ReservationId reservation) {
        return new ReservationEventCommand(
                new EventReceipt("inventory-service." + type, UUID.randomUUID(), type, order),
                new OrderId(order),
                reservation,
                UUID.randomUUID());
    }

    private <T> List<T> runTogether(List<Callable<T>> tasks) throws InterruptedException, ExecutionException {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(threads.submit(() -> {
                awaitLatch(start);
                return task.call();
            }));
        }
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            try {
                results.add(future.get(60, TimeUnit.SECONDS));
            } catch (java.util.concurrent.TimeoutException ex) {
                throw new AssertionError("concurrent task did not finish (deadlock?)", ex);
            }
        }
        return results;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
