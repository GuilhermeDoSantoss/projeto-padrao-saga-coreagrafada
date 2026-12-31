package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Consumer error handling against a real broker with topic auto-creation disabled, as in the stack
 * (ADR-004): retry of technical errors, immediate DLT of classified errors, and no offset commit while the
 * DLT cannot be written (blueprint §15.2).
 */
class DeadLetterErrorHandlersIT {

    static class ContractViolation extends RuntimeException {
        ContractViolation() {
            super("contract violation");
        }
    }

    private static final String SERVICE = "it-service";
    private static final ConsumerRetryProperties FAST_RETRY =
            new ConsumerRetryProperties(Duration.ofMillis(100), 2.0, Duration.ofMillis(200), Duration.ZERO, 3);

    static final KafkaContainer KAFKA =
            new KafkaContainer("apache/kafka:4.3.2").withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    private static Admin admin;
    private DefaultKafkaProducerFactory<String, String> producerFactory;
    private KafkaTemplate<String, String> template;
    private KafkaMessageListenerContainer<String, String> container;
    private final Map<String, AtomicInteger> deliveries = new ConcurrentHashMap<>();
    private final List<String> processed = new CopyOnWriteArrayList<>();
    private String topic;
    private String group;

    @BeforeAll
    static void startBroker() {
        KAFKA.start();
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }

    @AfterAll
    static void stopBroker() {
        admin.close();
        KAFKA.stop();
    }

    @AfterEach
    void tearDown() {
        if (container != null) {
            container.stop();
        }
        if (producerFactory != null) {
            producerFactory.destroy();
        }
    }

    @Test
    void technicalErrorsAreRetriedThenDeadLetteredWithoutBlockingThePartition() throws Exception {
        start(true);
        template.send(topic, "order-1", "technical").get(10, TimeUnit.SECONDS);
        template.send(topic, "order-2", "ok").get(10, TimeUnit.SECONDS);

        ConsumerRecord<String, String> dead = readOne(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE));

        assertThat(dead.key()).isEqualTo("order-1");
        assertThat(dead.value()).isEqualTo("technical");
        assertThat(header(dead, DeadLetterErrorHandlers.ERROR_CATEGORY_HEADER)).isEqualTo("TECHNICAL");
        assertThat(header(dead, "kafka_dlt-original-topic")).isEqualTo(topic);
        assertThat(deliveries.get("technical")).hasValue(3);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(processed).containsExactly("ok"));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(committedOffset()).isEqualTo(2L));
    }

    @Test
    void classifiedErrorsAreDeadLetteredOnTheFirstFailure() throws Exception {
        start(true);
        template.send(topic, "order-1", "contract").get(10, TimeUnit.SECONDS);

        ConsumerRecord<String, String> dead = readOne(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE));

        assertThat(header(dead, DeadLetterErrorHandlers.ERROR_CATEGORY_HEADER)).isEqualTo("CONTRACT");
        assertThat(deliveries.get("contract")).hasValue(1);
    }

    /**
     * Review finding L3: a CHECK or NOT NULL violation is deterministic, so retrying it only blocked the partition for
     * the whole backoff and then parked it as TECHNICAL (offered for replay). A duplicate key is different: it is the
     * loser of a concurrent insert, and the retry finds the winner's row (Inventory's ReservationAlreadyExists).
     */
    @Test
    void anIntegrityViolationIsSemanticAtOnceButADuplicateKeyIsRetried() throws Exception {
        start(true);
        template.send(topic, "order-1", "integrity").get(10, TimeUnit.SECONDS);
        template.send(topic, "order-2", "duplicate").get(10, TimeUnit.SECONDS);

        List<ConsumerRecord<String, String>> dead = readAll(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE), 2);

        assertThat(dead)
                .extracting(ConsumerRecord::value, r -> header(r, DeadLetterErrorHandlers.ERROR_CATEGORY_HEADER))
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("integrity", "SEMANTIC"),
                        org.assertj.core.groups.Tuple.tuple("duplicate", "TECHNICAL"));
        assertThat(deliveries.get("integrity")).as("never retried").hasValue(1);
        assertThat(deliveries.get("duplicate"))
                .as("retried like any technical error")
                .hasValue(3);
    }

    @Test
    void theOffsetIsNotCommittedWhileTheDeadLetterTopicCannotBeWritten() throws Exception {
        start(false); // the DLT does not exist and the broker will not create it
        template.send(topic, "order-1", "contract").get(10, TimeUnit.SECONDS);

        // null until the first delivery: the assertion then fails and is retried, where get() would end the wait
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(deliveries.get("contract")).hasValueGreaterThanOrEqualTo(2));
        assertThat(committedOffset()).isNull();

        createTopic(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE));
        ConsumerRecord<String, String> dead = readOne(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE));
        assertThat(dead.value()).isEqualTo("contract");
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(committedOffset()).isEqualTo(1L));
    }

    private void start(boolean withDeadLetterTopic) throws Exception {
        topic = "it.dlt." + UUID.randomUUID().toString().substring(0, 8);
        group = SERVICE + "." + topic;
        createTopic(topic);
        if (withDeadLetterTopic) {
            createTopic(DeadLetterErrorHandlers.deadLetterTopic(topic, SERVICE));
        }
        producerFactory = new DefaultKafkaProducerFactory<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.MAX_BLOCK_MS_CONFIG,
                2_000));
        template = new KafkaTemplate<>(producerFactory);

        var properties = new ContainerProperties(topic);
        properties.setGroupId(group);
        properties.setAckMode(ContainerProperties.AckMode.RECORD);
        properties.setMessageListener((MessageListener<String, String>) record -> {
            deliveries
                    .computeIfAbsent(record.value(), key -> new AtomicInteger())
                    .incrementAndGet();
            switch (record.value()) {
                case "technical" -> throw new IllegalStateException("database unavailable");
                case "contract" -> throw new ContractViolation();
                case "integrity" ->
                    throw new org.springframework.dao.DataIntegrityViolationException("CHECK constraint violated");
                case "duplicate" ->
                    throw new IllegalStateException(
                            "reservation already exists",
                            new org.springframework.dao.DuplicateKeyException("uk_stock_reservations_order"));
                default -> processed.add(record.value());
            }
        });
        container = new KafkaMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<>(consumerConfig(group)), properties);
        container.setCommonErrorHandler(DeadLetterErrorHandlers.create(
                template, SERVICE, FAST_RETRY, Map.of(ContractViolation.class, ErrorCategory.CONTRACT)));
        container.start();
    }

    private static void createTopic(String name) throws Exception {
        admin.createTopics(List.of(new NewTopic(name, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
    }

    private Long committedOffset() throws Exception {
        OffsetAndMetadata committed = admin.listConsumerGroupOffsets(group)
                .partitionsToOffsetAndMetadata()
                .get(10, TimeUnit.SECONDS)
                .get(new TopicPartition(topic, 0));
        return committed == null ? null : committed.offset();
    }

    private static List<ConsumerRecord<String, String>> readAll(String deadLetterTopic, int expected) {
        List<ConsumerRecord<String, String>> records = new java.util.ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(consumerConfig("reader-" + UUID.randomUUID()))) {
            consumer.subscribe(Set.of(deadLetterTopic));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (records.size() < expected && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
            }
        }
        assertThat(records).as("records on " + deadLetterTopic).hasSize(expected);
        return records;
    }

    private static ConsumerRecord<String, String> readOne(String deadLetterTopic) {
        try (var consumer = new KafkaConsumer<String, String>(consumerConfig("reader-" + UUID.randomUUID()))) {
            consumer.subscribe(Set.of(deadLetterTopic));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    return record;
                }
            }
        }
        throw new AssertionError("no record on " + deadLetterTopic);
    }

    private static Map<String, Object> consumerConfig(String groupId) {
        return Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                groupId,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
