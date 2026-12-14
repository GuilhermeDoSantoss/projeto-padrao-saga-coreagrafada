package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.IsolationLevelDataSourceAdapter;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Behavioural contract of {@link JdbcInbox} (ADR-006), run against both MySQL and PostgreSQL with real
 * concurrent transactions. Subclasses provide the database.
 */
abstract class AbstractJdbcInboxIT {

    private static final String CONSUMER = "it-service.orders.created";

    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private JdbcInbox inbox;
    private ExecutorService threads;

    protected abstract DataSource dataSource();

    protected abstract OutboxSqlDialect dialect();

    protected abstract String schemaScript();

    @BeforeEach
    void setUp() throws Exception {
        IsolationLevelDataSourceAdapter readCommitted = new IsolationLevelDataSourceAdapter();
        readCommitted.setTargetDataSource(dataSource());
        readCommitted.setIsolationLevelName("ISOLATION_READ_COMMITTED");
        readCommitted.afterPropertiesSet();
        jdbc = new JdbcTemplate(readCommitted);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(readCommitted));
        jdbc.execute("DROP TABLE IF EXISTS processed_messages");
        jdbc.execute("DROP TABLE IF EXISTS inbox_probe");
        try (var connection = dataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(schemaScript()));
        }
        inbox = new JdbcInbox(jdbc, dialect(), Clock.systemUTC());
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    @Test
    void refusesToRunOutsideATransaction() {
        assertThatIllegalStateException()
                .isThrownBy(() -> inbox.register(CONSUMER, UUID.randomUUID(), "orders.created", UUID.randomUUID()))
                .withMessageContaining("inside the consumer transaction");
    }

    @Test
    void secondDeliveryOfTheSameEventIsADuplicateAndRollsItsTransactionBack() {
        UUID eventId = UUID.randomUUID();
        transactions.executeWithoutResult(status -> register(eventId));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    register(eventId);
                    jdbc.update("INSERT INTO inbox_probe (id) VALUES (1)"); // never reached
                }))
                .isInstanceOf(DuplicateMessageException.class)
                .satisfies(ex ->
                        assertThat(((DuplicateMessageException) ex).eventId()).isEqualTo(eventId));
        assertThat(count("processed_messages")).isEqualTo(1);
        assertThat(count("inbox_probe")).isZero();
    }

    @Test
    void theEffectIsRolledBackWithTheRegistrationWhenTheBusinessStepFails() {
        UUID eventId = UUID.randomUUID();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    register(eventId);
                    jdbc.update("INSERT INTO inbox_probe (id) VALUES (1)");
                    throw new IllegalStateException("business step failed");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count("processed_messages")).isZero();
        // redelivery is processed normally
        transactions.executeWithoutResult(status -> register(eventId));
        assertThat(count("processed_messages")).isEqualTo(1);
    }

    @Test
    void theSameEventIsIndependentForEachConsumer() {
        UUID eventId = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            inbox.register("it-service.orders.created", eventId, "orders.created", UUID.randomUUID());
            inbox.register("other-service.orders.created", eventId, "orders.created", UUID.randomUUID());
        });

        assertThat(count("processed_messages")).isEqualTo(2);
    }

    @Test
    void aConcurrentDuplicateWaitsForTheFirstDeliveryAndThenFails() throws Exception {
        UUID eventId = UUID.randomUUID();
        CountDownLatch firstRegistered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Future<?> first = threads.submit(() -> transactions.executeWithoutResult(status -> {
            register(eventId);
            firstRegistered.countDown();
            await(releaseFirst);
        }));
        assertThat(firstRegistered.await(10, TimeUnit.SECONDS)).isTrue();

        Future<?> second = threads.submit(() -> transactions.executeWithoutResult(status -> register(eventId)));
        // the second insert is blocked on the primary key while the first transaction is open
        assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

        releaseFirst.countDown();
        first.get(10, TimeUnit.SECONDS);
        assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(DuplicateMessageException.class);
        assertThat(count("processed_messages")).isEqualTo(1);
    }

    @Test
    void aConcurrentDeliveryProceedsWhenTheFirstOneRollsBack() throws Exception {
        UUID eventId = UUID.randomUUID();
        CountDownLatch firstRegistered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Future<?> first = threads.submit(() -> transactions.executeWithoutResult(status -> {
            register(eventId);
            firstRegistered.countDown();
            await(releaseFirst);
            status.setRollbackOnly(); // e.g. lock timeout in the business step
        }));
        assertThat(firstRegistered.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Void> second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> register(eventId)), threads);
        // the second insert really waits on the primary key while the first transaction is open
        assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

        releaseFirst.countDown();
        first.get(10, TimeUnit.SECONDS);
        second.get(10, TimeUnit.SECONDS);

        assertThat(count("processed_messages")).isEqualTo(1);
    }

    @Test
    void outcomeIsRecordedInTheSameTransaction() {
        UUID eventId = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            register(eventId);
            inbox.recordOutcome(CONSUMER, eventId, InboxOutcome.ANOMALY);
        });

        assertThat(jdbc.queryForObject("SELECT outcome FROM processed_messages", String.class))
                .isEqualTo("ANOMALY");
    }

    @Test
    void recordingTheOutcomeOfAnUnregisteredEventFails() {
        assertThatIllegalStateException()
                .isThrownBy(() -> transactions.executeWithoutResult(
                        status -> inbox.recordOutcome(CONSUMER, UUID.randomUUID(), InboxOutcome.NO_OP)))
                .withMessageContaining("not registered");
    }

    @Test
    void purgeDeletesOnlyOldRecordsInBoundedBatches() {
        Instant now = Instant.now();
        JdbcInbox old = new JdbcInbox(jdbc, dialect(), Clock.fixed(now.minus(Duration.ofDays(31)), ZoneOffset.UTC));
        transactions.executeWithoutResult(status -> {
            for (int i = 0; i < 3; i++) {
                old.register(CONSUMER, UUID.randomUUID(), "orders.created", UUID.randomUUID());
            }
            register(UUID.randomUUID());
        });
        Instant cutoff = now.minus(Duration.ofDays(30));

        assertThat(inbox.purgeProcessedBefore(cutoff, 2)).isEqualTo(2);
        assertThat(inbox.purgeProcessedBefore(cutoff, 2)).isEqualTo(1);
        assertThat(inbox.purgeProcessedBefore(cutoff, 2)).isZero();
        assertThat(count("processed_messages")).isEqualTo(1);
    }

    private void register(UUID eventId) {
        inbox.register(CONSUMER, eventId, "orders.created", UUID.randomUUID());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
