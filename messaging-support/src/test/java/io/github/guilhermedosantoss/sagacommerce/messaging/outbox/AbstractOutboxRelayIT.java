package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.ClaimedEvent;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.CycleResult;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.Outcome;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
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
        jdbc = new JdbcTemplate(dataSource());
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource()));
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
        kafka.send(new ProducerRecord<>(topic, claimed.messageKey(), claimed.payload()))
                .get(10, TimeUnit.SECONDS);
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
        assertThat(consume(2)).hasSize(2); // duplicate publication, identifiable by eventId
        assertThat(eventId).isNotNull();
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

    // ---------------------------------------------------------------- helpers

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

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
