package io.github.guilhermedosantoss.sagacommerce.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared Spring context (MySQL + Kafka, profile {@code test} with the simulator scenarios) and helpers. Worker,
 * relay and retries are faster than in production; the policies themselves are unchanged.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "saga.messaging.outbox.relay.poll-interval=100ms",
            "saga.payments.worker.poll-interval=200ms",
            "saga.payments.unknown.initial-delay=300ms",
            "saga.payments.unknown.max-delay=1s",
            "saga.messaging.consumer.retry.initial-interval=200ms",
            "saga.messaging.consumer.retry.max-interval=400ms",
            "saga.messaging.consumer.retry.jitter=0ms",
            "saga.messaging.consumer.retry.max-deliveries=3"
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
public abstract class PaymentsIntegrationTest {

    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected KafkaContainer kafkaContainer;

    protected void publish(String topic, UUID orderId, String value) {
        try {
            kafka.send(topic, orderId.toString(), value).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot publish to " + topic, ex);
        }
    }

    /** A valid inventory.reserved v1 (event-catalog §4.2). */
    protected static String inventoryReserved(
            UUID eventId,
            UUID orderId,
            UUID reservationId,
            String customerId,
            String paymentType,
            int quantity,
            long unitPrice) {
        return """
                {"eventId":"%s","eventType":"inventory.reserved","schemaVersion":1,"producer":"inventory-service",
                 "aggregateType":"StockReservation","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:00.123Z",
                 "payload":{"orderId":"%s","reservationId":"%s","productId":"%s","quantity":%d,"unitPriceCents":%d,
                            "totalAmountCents":%d,"currency":"BRL","customerId":"%s","paymentType":"%s"}}""".formatted(
                        eventId,
                        reservationId,
                        orderId,
                        UUID.randomUUID(),
                        orderId,
                        reservationId,
                        UUID.randomUUID(),
                        quantity,
                        unitPrice,
                        unitPrice * quantity,
                        customerId,
                        paymentType);
    }

    protected String paymentStatus(UUID orderId) {
        List<String> status =
                jdbc.queryForList("SELECT status FROM payments WHERE order_id = ?", String.class, bytes(orderId));
        return status.isEmpty() ? null : status.getFirst();
    }

    protected Map<String, Object> awaitPayment(UUID orderId, String status) {
        await().atMost(Duration.ofSeconds(30)).until(() -> status.equals(paymentStatus(orderId)));
        return jdbc.queryForMap("SELECT * FROM payments WHERE order_id = ?", bytes(orderId));
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** {@code operation:result} of every provider attempt of the payment, in order. */
    protected java.util.List<String> attemptResults(UUID paymentId) {
        return jdbc.queryForList(
                "SELECT CONCAT(operation, ':', result) FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number",
                String.class,
                bytes(paymentId));
    }

    /**
     * Charges the provider holds for this payment. The key is the simulator's primary key, so on its own this can
     * only be 0 or 1; the check that makes "one charge" meaningful is that no charge exists under a key that is not
     * some payment's {@code provider_idempotency_key} (a second authorization with a new key would leave one).
     */
    protected int providerRecords(UUID paymentId) {
        assertThat(count("""
                        SELECT COUNT(*) FROM sim_provider_transactions s
                         WHERE NOT EXISTS (SELECT 1 FROM payments p WHERE p.provider_idempotency_key = s.idempotency_key)
                        """))
                .as("charges under a key that belongs to no payment")
                .isZero();
        return count("SELECT COUNT(*) FROM sim_provider_transactions WHERE idempotency_key = ?", paymentId.toString());
    }

    protected int outboxRows(String eventType, UUID orderId) {
        return count(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND message_key = ?",
                eventType,
                orderId.toString());
    }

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
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.toString().equals(r.key())) {
                        found.add(r);
                    }
                });
            }
            consumer.poll(Duration.ofSeconds(1)).forEach(r -> {
                if (key.toString().equals(r.key())) {
                    found.add(r);
                }
            });
        }
        return found;
    }

    protected static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    protected static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    protected static UUID uuid(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
