package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.ClaimedEvent;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.CycleResult;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.Outcome;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.OtelTestTracing;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.IsolationLevelDataSourceAdapter;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Behavioural contract of the outbox writer and relay, run against both MySQL and PostgreSQL with a
 * real Kafka broker. Subclasses provide the database.
 */
abstract class AbstractOutboxRelayIT {

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    static {
        KAFKA.start();
    }

    private final UuidV7Generator ids = new UuidV7Generator();
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private OutboxWriter writer;
    private DefaultKafkaProducerFactory<String, String> producerFactory;
    private KafkaTemplate<String, String> kafka;
    private String topic;

    protected abstract DataSource dataSource();

    protected abstract OutboxSqlDialect dialect();

    protected abstract String schemaScript();

    @BeforeEach
    void setUp() throws Exception {
        // the services run with READ COMMITTED (blueprint §16); MySQL's default would be REPEATABLE READ
        IsolationLevelDataSourceAdapter readCommitted = new IsolationLevelDataSourceAdapter();
        readCommitted.setTargetDataSource(dataSource());
        readCommitted.setIsolationLevelName("ISOLATION_READ_COMMITTED");
        readCommitted.afterPropertiesSet();
        jdbc = new JdbcTemplate(readCommitted);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(readCommitted));
        jdbc.execute("DROP TABLE IF EXISTS outbox_events");
        try (var connection = dataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(schemaScript()));
        }
        writer = new OutboxWriter(jdbc, dialect(), Clock.systemUTC());
        topic = "it.outbox." + UUID.randomUUID();
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
        }
        producerFactory = producerFactory(Map.of());
        kafka = new KafkaTemplate<>(producerFactory);
    }

    @AfterEach
    void tearDown() {
        producerFactory.destroy();
    }

    @Test
    void writerRefusesToRunOutsideATransaction() {
        assertThatIllegalStateException()
                .isThrownBy(() -> writer.append(message(UUID.randomUUID(), "{}")))
                .withMessageContaining("inside the business transaction");
    }

    @Test
    void writerCommitsAndRollsBackTogetherWithTheBusinessTransaction() {
        UUID aggregate = UUID.randomUUID();
        transactions.executeWithoutResult(status -> writer.append(message(aggregate, "{\"n\":1}")));
        transactions.executeWithoutResult(status -> {
            writer.append(message(aggregate, "{\"n\":2}"));
            status.setRollbackOnly(); // the business change failed
        });

        assertThat(statuses()).containsExactly("PENDING");
    }

    @Test
    void publishesPendingEventsAndMarksThemSentWithEventHeaders() {
        UUID eventId = append(UUID.randomUUID(), "{\"hello\":\"world\"}");

        CycleResult result = relay("relay-a").runOnce();

        assertThat(result.sent()).isEqualTo(1);
        assertThat(statuses()).containsExactly("SENT");
        ConsumerRecord<String, String> record = consume(1).getFirst();
        assertThat(header(record, "event-id")).isEqualTo(eventId.toString());
        assertThat(header(record, "event-type")).isEqualTo("it.event");
        assertThat(header(record, "schema-version")).isEqualTo("1");
        assertThat(record.value()).contains("hello");
    }

    @Test
    void theWriterStoresTheContextOfTheActiveSpanWithTheFact() {
        try (OtelTestTracing otel = new OtelTestTracing()) {
            OutboxWriter traced = new OutboxWriter(jdbc, dialect(), Clock.systemUTC(), otel.messageTracing);
            io.micrometer.tracing.Span request =
                    otel.tracer.nextSpan().name("http post").start();
            try (var ignored = otel.tracer.withSpan(request)) {
                transactions.executeWithoutResult(status -> traced.append(message(UUID.randomUUID(), "{}")));
            } finally {
                request.end();
            }
            assertThat(jdbc.queryForObject("SELECT traceparent FROM outbox_events", String.class))
                    .startsWith("00-" + request.context().traceId() + "-"
                            + request.context().spanId() + "-")
                    // flags 01 (sampled) or 03 (sampled + random trace id, W3C Trace Context level 2)
                    .matches(".*-0[13]$");
        }
    }

    @Test
    void anExplicitContextWinsAndNoContextStaysNull() {
        try (OtelTestTracing otel = new OtelTestTracing()) {
            OutboxWriter traced = new OutboxWriter(jdbc, dialect(), Clock.systemUTC(), otel.messageTracing);
            transactions.executeWithoutResult(status -> traced.append(message(UUID.randomUUID(), "{}")));
            OutboxMessage explicit = withTrace(message(UUID.randomUUID(), "{}"), STORED_TRACEPARENT);
            transactions.executeWithoutResult(status -> traced.append(explicit));
            assertThat(jdbc.queryForList("SELECT traceparent FROM outbox_events ORDER BY created_at", String.class))
                    .containsExactly(null, STORED_TRACEPARENT);
        }
    }

    @Test
    void theRelayPublishesInsideAChildSpanOfTheStoredContextAndRecordsItsMetrics() {
        try (OtelTestTracing otel = new OtelTestTracing()) {
            var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            OutboxRelay relay = new OutboxRelay(
                    jdbc,
                    transactions,
                    dialect(),
                    kafka,
                    Clock.systemUTC(),
                    settings(50),
                    "relay-traced",
                    new PublishFailureClassifier(),
                    otel.messageTracing,
                    new OutboxRelayMetrics(meters));
            OutboxMessage message = withTrace(message(UUID.randomUUID(), "{}"), STORED_TRACEPARENT);
            transactions.executeWithoutResult(status -> writer.append(message));

            assertThat(relay.runOnce().sent()).isEqualTo(1);

            var span = otel.finished().getFirst();
            assertThat(span.getName()).isEqualTo("outbox publish");
            assertThat(span.getTraceId()).isEqualTo(STORED_TRACE_ID);
            assertThat(span.getParentSpanId()).as("child of the stored context").isEqualTo("00f067aa0ba902b7");
            assertThat(span.getAttributes().asMap().toString()).contains("messaging.message.id=" + message.eventId());
            ConsumerRecord<String, String> record = consume(1).getFirst();
            assertThat(record.headers().headers("traceparent")).hasSize(1);
            assertThat(header(record, "traceparent")).startsWith("00-" + STORED_TRACE_ID + "-");
            assertThat(meters.get("saga.outbox.publications")
                            .tag("topic", topic)
                            .tag("outcome", "SENT")
                            .counter()
                            .count())
                    .isEqualTo(1.0);
            assertThat(meters.get("saga.outbox.publish.delay").timer().count()).isEqualTo(1);
        }
    }

    @Test
    void withoutATracerTheStoredContextStillTravelsInTheHeader() {
        transactions.executeWithoutResult(
                status -> writer.append(withTrace(message(UUID.randomUUID(), "{}"), STORED_TRACEPARENT)));

        relay("relay-plain").runOnce();

        assertThat(header(consume(1).getFirst(), "traceparent")).isEqualTo(STORED_TRACEPARENT);
    }

    @Test
    void keepsEventsPendingWhileTheBrokerIsDownAndPublishesWhenItReturns() {
        append(UUID.randomUUID(), "{}");
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            CycleResult duringOutage = relay("relay-a").runOnce();

            assertThat(duringOutage.retried()).isEqualTo(1);
            assertThat(statuses()).containsExactly("PENDING"); // never SENT without an acknowledgement
            assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_events", Integer.class))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events", String.class))
                    .contains("TimeoutException");
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        makeAllDue();

        assertThat(relay("relay-a").runOnce().sent()).isEqualTo(1);
        assertThat(statuses()).containsExactly("SENT");
        assertThat(consume(1)).hasSize(1);
    }

    @Test
    void preservesPublicationOrderPerAggregate() {
        UUID aggregate = UUID.randomUUID();
        UUID first = append(aggregate, "{\"seq\":1}");
        UUID second = append(aggregate, "{\"seq\":2}");
        jdbc.update(
                "UPDATE outbox_events SET next_attempt_at = ? WHERE id = ?",
                dialect().bindInstant(Instant.now().plus(Duration.ofHours(1))),
                dialect().bindUuid(first));

        assertThat(relay("relay-a").runOnce().claimed())
                .as("the newer event must wait while an older one of the same aggregate is unsent")
                .isZero();

        makeAllDue();
        assertThat(relay("relay-a").runOnce().sent()).isEqualTo(1);
        assertThat(relay("relay-a").runOnce().sent()).isEqualTo(1);
        assertThat(consume(2).stream().map(r -> header(r, "event-id")))
                .containsExactly(first.toString(), second.toString());
    }

    @Test
    void republishesWithTheSameEventIdAfterACrashAndFencesTheStaleRelay() throws Exception {
        UUID eventId = append(UUID.randomUUID(), "{}");
        OutboxRelay crashed = relay("relay-crashed");
        ClaimedEvent claimed = crashed.claim().getFirst();
        ProducerRecord<String, String> published = new ProducerRecord<>(topic, claimed.messageKey(), claimed.payload());
        published.headers().add("event-id", claimed.id().toString().getBytes(StandardCharsets.UTF_8));
        kafka.send(published).get(10, TimeUnit.SECONDS);
        // ... crash before marking SENT; the lease expires
        jdbc.update(
                "UPDATE outbox_events SET lease_until = ?",
                dialect().bindInstant(Instant.now().minus(Duration.ofMinutes(1))));

        CycleResult recovery = relay("relay-b").runOnce();

        assertThat(recovery.sent()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_events", Integer.class))
                .isEqualTo(2);
        assertThat(crashed.markSent(claimed))
                .as("stale relay must be fenced off")
                .isEqualTo(Outcome.LEASE_LOST);
        assertThat(statuses()).containsExactly("SENT");
        List<ConsumerRecord<String, String>> records = consume(2);
        assertThat(records).as("at-least-once: the record was published twice").hasSize(2);
        assertThat(records)
                .as("both copies carry the same eventId, so consumers can deduplicate")
                .extracting(r -> header(r, "event-id"))
                .containsOnly(eventId.toString());
    }

    @Test
    void concurrentRelaysNeverClaimTheSameEvent() throws Exception {
        int events = 60;
        for (int i = 0; i < events; i++) {
            append(UUID.randomUUID(), "{\"i\":" + i + "}");
        }
        OutboxRelay a = relay("relay-a", 7);
        OutboxRelay b = relay("relay-b", 7);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> runs = new ArrayList<>();
            for (OutboxRelay relay : List.of(a, b)) {
                runs.add(pool.submit(() -> {
                    int sent = 0;
                    CycleResult result;
                    do {
                        result = relay.runOnce();
                        sent += result.sent();
                    } while (result.claimed() > 0);
                    return sent;
                }));
            }
            int totalSent = runs.get(0).get(60, TimeUnit.SECONDS) + runs.get(1).get(60, TimeUnit.SECONDS);
            assertThat(totalSent).isEqualTo(events);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForList("SELECT attempts FROM outbox_events", Integer.class))
                .containsOnly(1);
        List<ConsumerRecord<String, String>> records = consume(events);
        Set<String> uniqueIds = records.stream().map(r -> header(r, "event-id")).collect(Collectors.toSet());
        assertThat(records).hasSize(events);
        assertThat(uniqueIds).hasSize(events);
    }

    @Test
    void aClaimLocksOnlyTheRowsItReturns() throws Exception {
        for (int i = 0; i < 3; i++) {
            append(UUID.randomUUID(), "{}");
        }
        OutboxRelay first = relay("relay-a", 1);
        OutboxRelay second = relay("relay-b", 1);
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            transactions.executeWithoutResult(status -> {
                // relay-a's claim joins this transaction, so its row locks stay held while relay-b claims
                List<ClaimedEvent> mine = first.claim();
                List<ClaimedEvent> theirs = await(other.submit(second::claim));
                assertThat(mine).hasSize(1);
                assertThat(theirs)
                        .as("a concurrent relay must still find work: only the returned row may be locked")
                        .hasSize(1);
                assertThat(theirs.getFirst().id()).isNotEqualTo(mine.getFirst().id());
            });
        } finally {
            other.shutdownNow();
        }
    }

    @Test
    void aSynchronousSendFailureEndsTheCycleWithoutBlockingOnEveryRecord() {
        for (int i = 0; i < 4; i++) {
            append(UUID.randomUUID(), "{}");
        }
        // a cold producer (no metadata yet) blocks for max.block.ms on every send while the broker is down
        DefaultKafkaProducerFactory<String, String> cold =
                producerFactory(Map.of(ProducerConfig.MAX_BLOCK_MS_CONFIG, 2_000));
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            OutboxRelay relay = new OutboxRelay(
                    jdbc,
                    transactions,
                    dialect(),
                    new KafkaTemplate<>(cold),
                    Clock.systemUTC(),
                    settings(50),
                    "relay-cold",
                    new PublishFailureClassifier());
            long start = System.nanoTime();

            CycleResult result = relay.runOnce();

            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            assertThat(result.retried()).isEqualTo(4);
            assertThat(elapsed)
                    .as(
                            "4 records x max.block.ms would exceed the lease budget; the cycle must stop at the first failure")
                    .isLessThan(Duration.ofMillis(5_000));
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
            cold.destroy();
        }
        assertThat(statuses()).containsOnly("PENDING");
    }

    /**
     * Review finding M1: the limit of unclassified failures used to be compared with {@code attempts}, which also
     * counts retriable failures and lease reclaims. After a long broker outage, the first unclassified failure parked
     * the event at once and blocked its aggregate. Only unclassified failures count now.
     */
    @Test
    void anUnclassifiedFailureAfterALongOutageIsRetriedUntilItsOwnLimit() {
        append(UUID.randomUUID(), "{}");
        jdbc.update("UPDATE outbox_events SET attempts = 10"); // ten retriable failures during the outage
        KafkaTemplate<String, String> broken = new KafkaTemplate<>(producerFactory(Map.of())) {
            @Override
            public java.util.concurrent.CompletableFuture<org.springframework.kafka.support.SendResult<String, String>>
                    send(org.apache.kafka.clients.producer.ProducerRecord<String, String> record) {
                return java.util.concurrent.CompletableFuture.failedFuture(
                        new IllegalStateException("producer closed"));
            }
        };
        OutboxRelay relay = new OutboxRelay(
                jdbc,
                transactions,
                dialect(),
                broken,
                Clock.systemUTC(),
                settings(50),
                "relay-broken",
                new PublishFailureClassifier());

        for (int failure = 1; failure < 3; failure++) {
            assertThat(relay.runOnce().retried())
                    .as("unclassified failure %d of 3 is retried", failure)
                    .isEqualTo(1);
            assertThat(statuses()).containsExactly("PENDING");
            makeAllDue();
        }
        assertThat(relay.runOnce().parked())
                .as("the third one reaches the limit")
                .isEqualTo(1);
        assertThat(statuses()).containsExactly("PARKED");
        assertThat(jdbc.queryForObject("SELECT unclassified_failures FROM outbox_events", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void parksEventsThatCanNeverBePublished() {
        append(UUID.randomUUID(), "{\"blob\":\"" + "x".repeat(4_000) + "\"}");
        DefaultKafkaProducerFactory<String, String> tiny =
                producerFactory(Map.of(ProducerConfig.MAX_REQUEST_SIZE_CONFIG, 1_024));
        try {
            OutboxRelay relay = new OutboxRelay(
                    jdbc,
                    transactions,
                    dialect(),
                    new KafkaTemplate<>(tiny),
                    Clock.systemUTC(),
                    settings(50),
                    "relay-tiny",
                    new PublishFailureClassifier());

            assertThat(relay.runOnce().parked()).isEqualTo(1);
        } finally {
            tiny.destroy();
        }
        assertThat(statuses()).containsExactly("PARKED");
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events", String.class))
                .contains("RecordTooLargeException");
        assertThat(relay("relay-a").runOnce().claimed())
                .as("parked events are never claimed again")
                .isZero();
    }

    @Test
    void thePurgeDeletesOnlyOldSentRowsAndNeverAnUnpublishedOrParkedEvent() {
        Instant old = Instant.now().minus(Duration.ofDays(10));
        UUID oldSent = append(UUID.randomUUID(), "{\"n\":1}");
        UUID recentSent = append(UUID.randomUUID(), "{\"n\":2}");
        UUID oldPending = append(UUID.randomUUID(), "{\"n\":3}");
        UUID oldParked = append(UUID.randomUUID(), "{\"n\":4}");
        UUID oldInFlight = append(UUID.randomUUID(), "{\"n\":5}");
        setStatus(oldSent, "SENT", old);
        setStatus(recentSent, "SENT", Instant.now());
        backdate(oldPending, old);
        setStatus(oldParked, "PARKED", old);
        jdbc.update(
                "UPDATE outbox_events SET status = 'IN_FLIGHT', lease_owner = 'x', lease_until = ?, created_at = ? WHERE id = ?",
                dialect().bindInstant(Instant.now().plusSeconds(60)),
                dialect().bindInstant(old),
                dialect().bindUuid(oldInFlight));
        OutboxMaintenance maintenance = new OutboxMaintenance(jdbc, dialect());

        OutboxBacklog backlog = maintenance.backlog();
        int purged = new OutboxMaintenanceJob(
                        maintenance,
                        new OutboxMaintenanceProperties(
                                true, Duration.ofDays(7), Duration.ofHours(1), 1, Duration.ofSeconds(30)),
                        Clock.systemUTC(),
                        null)
                .purgeNow();

        assertThat(purged).as("batch size 1, looped until no batch is full").isEqualTo(1);
        assertThat(ids()).containsExactlyInAnyOrder(recentSent, oldPending, oldParked, oldInFlight);
        assertThat(backlog.pending()).isEqualTo(1);
        assertThat(backlog.inFlight()).isEqualTo(1);
        assertThat(backlog.parked()).isEqualTo(1);
        assertThat(backlog.oldestPendingAge(Instant.now())).isGreaterThan(Duration.ofDays(9));
        assertThat(new OutboxMaintenance(jdbc, dialect())
                        .purgeSentBefore(Instant.now().plusSeconds(1), 10))
                .as("only the recent SENT row is left to purge")
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private void setStatus(UUID id, String status, Instant at) {
        jdbc.update(
                "UPDATE outbox_events SET status = ?, published_at = ?, created_at = ? WHERE id = ?",
                status,
                "SENT".equals(status) ? dialect().bindInstant(at) : null,
                dialect().bindInstant(at),
                dialect().bindUuid(id));
    }

    private void backdate(UUID id, Instant at) {
        jdbc.update(
                "UPDATE outbox_events SET created_at = ? WHERE id = ?",
                dialect().bindInstant(at),
                dialect().bindUuid(id));
    }

    private List<UUID> ids() {
        return jdbc.query("SELECT id FROM outbox_events", (rs, row) -> dialect().readUuid(rs, "id"));
    }

    private UUID append(UUID aggregateId, String payload) {
        OutboxMessage message = message(aggregateId, payload);
        transactions.executeWithoutResult(status -> writer.append(message));
        return message.eventId();
    }

    private OutboxMessage message(UUID aggregateId, String payload) {
        return new OutboxMessage(
                ids.next(),
                "ItAggregate",
                aggregateId,
                "it.event",
                topic,
                aggregateId.toString(),
                1,
                payload,
                aggregateId,
                null,
                null,
                null);
    }

    private static final String STORED_TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String STORED_TRACEPARENT = "00-" + STORED_TRACE_ID + "-00f067aa0ba902b7-01";

    private static OutboxMessage withTrace(OutboxMessage message, String traceparent) {
        return new OutboxMessage(
                message.eventId(),
                message.aggregateType(),
                message.aggregateId(),
                message.eventType(),
                message.topic(),
                message.messageKey(),
                message.schemaVersion(),
                message.payload(),
                message.correlationId(),
                message.causationId(),
                traceparent,
                null);
    }

    private OutboxRelay relay(String instanceId) {
        return relay(instanceId, 50);
    }

    private OutboxRelay relay(String instanceId, int batchSize) {
        return new OutboxRelay(
                jdbc,
                transactions,
                dialect(),
                kafka,
                Clock.systemUTC(),
                settings(batchSize),
                instanceId,
                new PublishFailureClassifier());
    }

    private static OutboxProperties.Relay settings(int batchSize) {
        return new OutboxProperties.Relay(
                true,
                Duration.ofMillis(200),
                batchSize,
                Duration.ofSeconds(30),
                Duration.ofSeconds(15),
                Duration.ofMillis(100),
                Duration.ofSeconds(1),
                0.0,
                3,
                null);
    }

    private List<String> statuses() {
        return jdbc.queryForList("SELECT status FROM outbox_events ORDER BY created_at", String.class);
    }

    private void makeAllDue() {
        jdbc.update(
                "UPDATE outbox_events SET next_attempt_at = ? WHERE status = 'PENDING'",
                dialect().bindInstant(Instant.now().minusSeconds(1)));
    }

    private DefaultKafkaProducerFactory<String, String> producerFactory(Map<String, Object> overrides) {
        Map<String, Object> config = new HashMap<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.ACKS_CONFIG,
                "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG,
                3_000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                2_000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                5_000,
                ProducerConfig.LINGER_MS_CONFIG,
                0));
        config.putAll(overrides);
        return new DefaultKafkaProducerFactory<>(config);
    }

    private List<ConsumerRecord<String, String>> consume(int expected) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class);
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (records.size() < expected && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
            }
            // keep polling briefly to detect unexpected extra records
            consumer.poll(Duration.ofSeconds(1)).forEach(records::add);
        }
        return records;
    }

    private static <T> T await(Future<T> future) {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
