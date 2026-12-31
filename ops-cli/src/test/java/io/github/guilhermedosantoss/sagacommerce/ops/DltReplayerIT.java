package io.github.guilhermedosantoss.sagacommerce.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.kafka.KafkaContainer;

/**
 * The replay tool against a real broker without topic auto-creation: identity and headers preserved, audit trail,
 * no second replay, no replay of contract errors, dry run and readiness gate without effects, and replay status.
 */
class DltReplayerIT {

    private static final KafkaContainer KAFKA =
            new KafkaContainer("apache/kafka:4.3.2").withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    private static DltReplayer replayer;

    @BeforeAll
    static void start() {
        KAFKA.start();
        replayer = new DltReplayer(KAFKA.getBootstrapServers(), new ReplayPolicy(3), Clock.systemUTC());
    }

    @AfterAll
    static void stop() {
        replayer.close();
        KAFKA.stop();
    }

    @Test
    void replaysAParkedTechnicalFailureWithItsIdentityOnceAndAuditsIt() {
        String topic = topics();
        String key = UUID.randomUUID().toString();
        String value = envelope(key);
        park(topic, key, value, "TECHNICAL", 0);

        List<ReplayResult> results =
                replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "db back", false, ReadinessCheck.none());

        assertThat(results).singleElement().satisfies(r -> assertThat(r.outcome())
                .isEqualTo(ReplayResult.Outcome.REPLAYED));
        ConsumerRecord<String, String> republished = readOne(topic);
        assertThat(republished.key()).as("same key: same partition, same order").isEqualTo(key);
        assertThat(republished.value())
                .as("same envelope: same eventId, correlation, causation")
                .isEqualTo(value);
        assertThat(header(republished, "event-id")).isEqualTo("evt-" + key);
        assertThat(header(republished, "x-replay-count")).isEqualTo("1");
        assertThat(header(republished, "x-replay-of")).isEqualTo(topic + ".svc.dlt:0:0");
        assertThat(header(republished, "x-replayed-by")).isEqualTo("it-operator");
        assertThat(republished.headers().lastHeader("kafka_dlt-exception-message"))
                .as("dead-letter diagnostics are not carried back")
                .isNull();
        assertThat(republished.headers().lastHeader("x-error-category")).isNull();

        List<ReplayResult> again =
                replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "again", false, ReadinessCheck.none());
        assertThat(again).singleElement().satisfies(r -> assertThat(r.outcome())
                .isEqualTo(ReplayResult.Outcome.SKIPPED_ALREADY_REPLAYED));
        assertThat(replayer.auditTrail().stream()
                        .filter(e -> e.dltRecord().equals(topic + ".svc.dlt:0:0"))
                        .map(ReplayAuditLog.Entry::action))
                .containsExactly("STARTED", "REPLAYED");
    }

    @Test
    void contractErrorsAndRecordsThatKeepFailingStayParked() {
        String topic = topics();
        park(topic, UUID.randomUUID().toString(), "{\"eventId\":\"x\"}", "CONTRACT", 0);
        park(topic, UUID.randomUUID().toString(), envelope("y"), "TECHNICAL", 3);

        List<ReplayResult> results =
                replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "try", false, ReadinessCheck.none());

        assertThat(results).extracting(ReplayResult::outcome).containsOnly(ReplayResult.Outcome.SKIPPED_MANUAL);
        assertThat(endOffset(topic)).as("nothing republished").isZero();
    }

    @Test
    void dryRunAndAFailedReadinessCheckHaveNoEffect() {
        String topic = topics();
        park(topic, UUID.randomUUID().toString(), envelope("z"), "TECHNICAL", 0);

        List<ReplayResult> dry =
                replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "check", true, ReadinessCheck.none());
        assertThat(dry).singleElement().satisfies(r -> assertThat(r.outcome())
                .isEqualTo(ReplayResult.Outcome.WOULD_REPLAY));
        assertThatThrownBy(() -> replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "go", false, () -> {
                    throw new IllegalStateException("inventory-service is not ready");
                }))
                .hasMessageContaining("not ready");

        assertThat(endOffset(topic)).isZero();
        assertThat(replayer.auditTrail()).noneMatch(e -> e.dltRecord().startsWith(topic + ".svc.dlt:"));
        assertThatThrownBy(() -> replayer.replay(topic + ".svc.dlt", List.of(), " ", "x", false, ReadinessCheck.none()))
                .as("every replay is attributed")
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void statusFollowsTheReplayUntilTheGroupConsumesItOrParksItAgain() throws Exception {
        String topic = topics();
        String consumed = UUID.randomUUID().toString();
        String failing = UUID.randomUUID().toString();
        park(topic, consumed, envelope(consumed), "TECHNICAL", 0);
        park(topic, failing, envelope(failing), "TECHNICAL", 0);
        replayer.replay(topic + ".svc.dlt", List.of(), "it-operator", "db back", false, ReadinessCheck.none());

        assertThat(replayer.status(topic + ".svc.dlt"))
                .extracting(ReplayStatus::state)
                .containsOnly(ReplayStatus.State.WAITING);

        // the group consumes both replays; the second one fails again and is parked with x-replay-of
        commit("svc." + topic, new TopicPartition(topic, 0), 2);
        Map<String, String> again = Map.of("x-replay-of", topic + ".svc.dlt:0:1", "x-replay-count", "1");
        park(topic, failing, envelope(failing), "TECHNICAL", 1, again);

        assertThat(replayer.status(topic + ".svc.dlt"))
                .extracting(s -> s.audit().dltRecord() + "=" + s.state())
                .containsExactlyInAnyOrder(topic + ".svc.dlt:0:0=CONSUMED", topic + ".svc.dlt:0:1=PARKED_AGAIN");
        assertThat(replayer.inventory()).containsEntry(topic + ".svc.dlt", 3L);
    }

    /** A typo reads an empty topic: "0 record(s)" and exit 0 would tell the operator that nothing is parked. */
    @Test
    void aTopicOrRecordThatDoesNotExistIsAnErrorNotAnEmptyResult() {
        String topic = topics();
        String dlt = topic + ".svc.dlt";
        park(topic, UUID.randomUUID().toString(), envelope("typo"), "TECHNICAL", 0);
        var output = new ByteArrayOutputStream();
        OpsCli cli = new OpsCli(new PrintStream(output, true, StandardCharsets.UTF_8));
        String bootstrap = KAFKA.getBootstrapServers();

        for (String command : List.of("list", "status")) {
            assertThat(cli.run(new String[] {"--bootstrap", bootstrap, command, topic + ".scv.dlt"}))
                    .as(command)
                    .isEqualTo(1);
        }
        assertThat(output.toString(StandardCharsets.UTF_8)).contains(topic + ".scv.dlt is not a dead-letter topic");

        long before = endOffset(topic);
        assertThat(cli.run(new String[] {
                    "--bootstrap",
                    bootstrap,
                    "replay",
                    dlt,
                    "--record",
                    dlt + ":0:999",
                    "--operator",
                    "ana",
                    "--reason",
                    "typo",
                    "--skip-ready-check"
                }))
                .isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("no record parked at [" + dlt + ":0:999]");
        assertThat(endOffset(topic)).as("nothing republished").isEqualTo(before);
    }

    @Test
    void theCommandLineListsReplaysAndReportsUsageErrors() {
        String topic = topics();
        park(topic, UUID.randomUUID().toString(), envelope("cli"), "SEMANTIC", 0);
        var output = new ByteArrayOutputStream();
        OpsCli cli = new OpsCli(new PrintStream(output, true, StandardCharsets.UTF_8));

        assertThat(cli.run(new String[] {"--bootstrap", KAFKA.getBootstrapServers(), "list", topic + ".svc.dlt"}))
                .isZero();
        assertThat(output.toString(StandardCharsets.UTF_8))
                .contains("SEMANTIC")
                .contains("MANUAL")
                .contains("origin     " + topic + ":2:41");
        assertThat(cli.run(new String[] {
                    "--bootstrap", KAFKA.getBootstrapServers(), "replay", topic + ".svc.dlt", "--operator", "x"
                }))
                .as("a replay without a reason is refused")
                .isEqualTo(1);
        long before = endOffset(topic);
        assertThat(cli.run(new String[] {
                    "--bootstrap",
                    KAFKA.getBootstrapServers(),
                    "replay",
                    topic + ".svc.dlt",
                    "--operator",
                    "x",
                    "--reason",
                    "y"
                }))
                .as("a replay without --ready-url must say so explicitly with --skip-ready-check (audit D6)")
                .isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("--skip-ready-check");
        assertThat(endOffset(topic)).as("nothing republished").isEqualTo(before);
    }

    @Test
    void aReplayLeftInDoubtIsNeverRepublishedBlindlyAndIsSettledFromTheOriginalTopic() {
        // not published: the run died between STARTED and the send
        String lost = topics();
        String lostKey = UUID.randomUUID().toString();
        park(lost, lostKey, envelope(lostKey), "TECHNICAL", 0);
        String lostRecord = lost + ".svc.dlt:0:0";
        appendAudit("STARTED", lostRecord, lost);

        assertThat(replayer.replay(lost + ".svc.dlt", List.of(), "it-operator", "retry", false, ReadinessCheck.none()))
                .singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo(ReplayResult.Outcome.SKIPPED_ALREADY_REPLAYED));
        assertThat(endOffset(lost))
                .as("an in-doubt record is not republished blindly")
                .isZero();
        assertThat(replayer.status(lost + ".svc.dlt")).singleElement().satisfies(st -> assertThat(st.state())
                .isEqualTo(ReplayStatus.State.IN_DOUBT));

        assertThat(replayer.resolveInDoubt(lost + ".svc.dlt", "it-operator", "relay host crashed"))
                .singleElement()
                .satisfies(st -> assertThat(st.audit().action()).isEqualTo("FAILED"));
        assertThat(replayer.replay(lost + ".svc.dlt", List.of(), "it-operator", "retry", false, ReadinessCheck.none()))
                .singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo(ReplayResult.Outcome.REPLAYED));
        assertThat(endOffset(lost)).isEqualTo(1);

        // published: the run died after the send and before REPLAYED was written
        String sent = topics();
        String sentKey = UUID.randomUUID().toString();
        park(sent, sentKey, envelope(sentKey), "TECHNICAL", 0);
        String sentRecord = sent + ".svc.dlt:0:0";
        appendAudit("STARTED", sentRecord, sent);
        var republished = new ProducerRecord<>(sent, sentKey, envelope(sentKey));
        republished.headers().add("x-replay-of", utf8(sentRecord));
        try (var producer = new KafkaProducer<String, String>(producerProperties())) {
            producer.send(republished).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        assertThat(replayer.resolveInDoubt(sent + ".svc.dlt", "it-operator", "relay host crashed"))
                .singleElement()
                .satisfies(st -> {
                    assertThat(st.audit().action()).isEqualTo("REPLAYED");
                    assertThat(st.audit().replayedTo()).isEqualTo(sent + ":0:0");
                });
        assertThat(replayer.replay(sent + ".svc.dlt", List.of(), "it-operator", "retry", false, ReadinessCheck.none()))
                .singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo(ReplayResult.Outcome.SKIPPED_ALREADY_REPLAYED));
        assertThat(endOffset(sent))
                .as("found in the original topic: never published twice")
                .isEqualTo(1);
    }

    /** Writes an audit line as an interrupted run would have left it. */
    private static void appendAudit(String action, String dltRecord, String originalTopic) {
        try (var producer = new KafkaProducer<String, String>(producerProperties())) {
            new ReplayAuditLog(KAFKA.getBootstrapServers(), producer)
                    .append(new ReplayAuditLog.Entry(
                            action,
                            dltRecord,
                            "evt",
                            originalTopic,
                            originalTopic,
                            "svc." + originalTopic,
                            null,
                            "crashed-run",
                            "test",
                            null,
                            java.time.Instant.now()));
        }
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** A fresh original topic and its dead-letter topic, as the services provision them. */
    private static String topics() {
        String topic = "it-" + UUID.randomUUID().toString().substring(0, 8);
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(
                            List.of(new NewTopic(topic, 1, (short) 1), new NewTopic(topic + ".svc.dlt", 1, (short) 1)))
                    .all()
                    .get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return topic;
    }

    private static void park(String topic, String key, String value, String category, int replays) {
        park(topic, key, value, category, replays, Map.of());
    }

    /** A dead letter shaped like the ones Spring Kafka's recoverer and the saga's error handler write. */
    private static void park(
            String topic, String key, String value, String category, int replays, Map<String, String> extra) {
        var record = new ProducerRecord<>(topic + ".svc.dlt", key, value);
        record.headers().add("event-id", utf8("evt-" + key));
        record.headers().add("event-type", utf8(topic));
        record.headers().add("kafka_dlt-original-topic", utf8(topic));
        record.headers()
                .add(
                        "kafka_dlt-original-partition",
                        ByteBuffer.allocate(4).putInt(2).array());
        record.headers()
                .add(
                        "kafka_dlt-original-offset",
                        ByteBuffer.allocate(8).putLong(41).array());
        record.headers().add("kafka_dlt-original-consumer-group", utf8("svc." + topic));
        record.headers()
                .add(
                        "kafka_dlt-exception-fqcn",
                        utf8("org.springframework.kafka.listener.ListenerExecutionFailedException"));
        record.headers().add("kafka_dlt-exception-message", utf8("Connection is not available, request timed out"));
        record.headers().add("x-error-category", utf8(category));
        if (replays > 0 && !extra.containsKey("x-replay-count")) {
            record.headers().add("x-replay-count", utf8(Integer.toString(replays)));
        }
        extra.forEach((name, v) -> record.headers().add(name, utf8(v)));
        try (var producer = new KafkaProducer<String, String>(producerProperties())) {
            producer.send(record).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ConsumerRecord<String, String> readOne(String topic) {
        List<ConsumerRecord<String, String>> records = new TopicReader(KAFKA.getBootstrapServers()).readAll(topic);
        assertThat(records).hasSize(1);
        return records.getFirst();
    }

    private static long endOffset(String topic) {
        return new TopicReader(KAFKA.getBootstrapServers()).readAll(topic).size();
    }

    private static void commit(String group, TopicPartition partition, long offset) throws Exception {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (var consumer = new KafkaConsumer<String, String>(properties)) {
            consumer.assign(List.of(partition));
            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(offset)), Duration.ofSeconds(10));
        }
    }

    private static Properties producerProperties() {
        Properties properties = new Properties();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return properties;
    }

    private static String envelope(String id) {
        return "{\"eventId\":\"evt-" + id + "\",\"eventType\":\"orders.created\",\"correlationId\":\"" + id + "\"}";
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
