package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared Spring context (PostgreSQL + Kafka) and helpers of the Inventory integration tests. Every test works
 * on its own products and orders, so tests never depend on each other's data. Relay and consumer retries are
 * faster than in production to keep the suite short; the policies themselves are unchanged.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "saga.messaging.outbox.relay.poll-interval=100ms",
            "saga.messaging.consumer.retry.initial-interval=200ms",
            "saga.messaging.consumer.retry.max-interval=400ms",
            "saga.messaging.consumer.retry.jitter=0ms",
            "saga.messaging.consumer.retry.max-deliveries=3"
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
public abstract class InventoryIntegrationTest {

    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected KafkaContainer kafkaContainer;

    protected RestClient rest() {
        return RestClient.create("http://localhost:" + port);
    }

    protected UUID createProduct(String name, long unitPriceCents, int quantity) {
        ResponseEntity<JsonNode> created = post(
                "/api/v1/products",
                null,
                "{\"name\":\"%s\",\"unitPriceCents\":%d,\"initialQuantity\":%d}"
                        .formatted(name, unitPriceCents, quantity));
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(created.getBody().get("productId").asString());
    }

    protected ResponseEntity<JsonNode> post(String path, String idempotencyKey, String body) {
        var request = rest().post().uri(path).contentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.body(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {})
                .toEntity(JsonNode.class);
    }

    protected ResponseEntity<JsonNode> get(String path) {
        return rest().get()
                .uri(path)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {})
                .toEntity(JsonNode.class);
    }

    protected void publish(String topic, UUID orderId, String value) {
        try {
            kafka.send(topic, orderId.toString(), value).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot publish to " + topic, ex);
        }
    }

    protected static String ordersCreated(UUID eventId, UUID orderId, UUID productId, int quantity) {
        return """
                {"eventId":"%s","eventType":"orders.created","schemaVersion":1,"producer":"orders-service",
                 "aggregateType":"Order","aggregateId":"%s","correlationId":"%s","causationId":null,
                 "occurredAt":"2026-12-14T10:00:00.123Z",
                 "payload":{"orderId":"%s","customerId":"demo-customer-001","productId":"%s","quantity":%d,
                            "paymentType":"PIX"}}""".formatted(eventId, orderId, orderId, orderId, productId, quantity);
    }

    protected static String ordersConfirmed(UUID eventId, UUID orderId, UUID reservationId) {
        return """
                {"eventId":"%s","eventType":"orders.confirmed","schemaVersion":1,"producer":"orders-service",
                 "aggregateType":"Order","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:05Z",
                 "payload":{"orderId":"%s","reservationId":"%s","paymentId":"%s"}}""".formatted(eventId, orderId, orderId, UUID.randomUUID(), orderId, reservationId, UUID.randomUUID());
    }

    protected static String paymentsDenied(UUID eventId, UUID orderId, UUID reservationId, UUID paymentId) {
        return paymentsDenied(eventId, orderId, reservationId, paymentId, 1_000);
    }

    /** {@code amountCents} must equal the reservation total, or the denial is a semantic error. */
    protected static String paymentsDenied(
            UUID eventId, UUID orderId, UUID reservationId, UUID paymentId, long amountCents) {
        return """
                {"eventId":"%s","eventType":"payments.denied","schemaVersion":1,"producer":"payments-service",
                 "aggregateType":"Payment","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:05Z",
                 "payload":{"orderId":"%s","paymentId":"%s","reservationId":"%s","amountCents":%d,
                            "currency":"BRL","reason":"CARD_DECLINED"}}""".formatted(
                        eventId, paymentId, orderId, UUID.randomUUID(), orderId, paymentId, reservationId, amountCents);
    }

    /** Waits for the reservation decision of an order and returns its row. */
    protected Map<String, Object> awaitReservation(UUID orderId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> reservationCount(orderId) == 1);
        return jdbc.queryForMap("SELECT * FROM stock_reservations WHERE order_id = ?", orderId);
    }

    protected int reservationCount(UUID orderId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM stock_reservations WHERE order_id = ?", Integer.class, orderId);
    }

    protected String reservationStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM stock_reservations WHERE order_id = ?", String.class, orderId);
    }

    /** {available, reserved, sold} as persisted. */
    protected List<Integer> balances(UUID productId) {
        return jdbc.queryForObject(
                "SELECT available, reserved, sold FROM stock_levels WHERE product_id = ?",
                (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3)),
                productId);
    }

    /** Outbox rows of an event type for an order: written in the same transaction as the decision. */
    protected int outboxRows(String eventType, UUID orderId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND message_key = ?",
                Integer.class,
                eventType,
                orderId.toString());
    }

    protected String inboxOutcome(String consumer, UUID eventId) {
        List<String> outcomes = jdbc.queryForList(
                "SELECT outcome FROM processed_messages WHERE consumer_name = ? AND event_id = ?",
                String.class,
                consumer,
                eventId);
        return outcomes.isEmpty() ? null : outcomes.getFirst();
    }

    /** Every record with this key on the topic, read from the beginning of all partitions. */
    protected List<ConsumerRecord<String, String>> records(String topic, UUID key, int expected) {
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-reader-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false))) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (PartitionInfo info : consumer.partitionsFor(topic, Duration.ofSeconds(10))) {
                partitions.add(new TopicPartition(topic, info.partition()));
            }
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (System.nanoTime() < deadline && found.size() < expected) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.toString().equals(record.key())) {
                        found.add(record);
                    }
                }
            }
            // drain a little longer so an unexpected extra record would be caught
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(1))) {
                if (key.toString().equals(record.key())) {
                    found.add(record);
                }
            }
        }
        return found;
    }

    protected static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), java.nio.charset.StandardCharsets.UTF_8);
    }
}
