package io.github.guilhermedosantoss.sagacommerce.orders;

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
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * Failure scenarios of the Transactional Outbox with the real application (E2E-05 and E2E-07, partial
 * for Phase 2): the broker is paused while orders are accepted, and the service is restarted between
 * commit and publication. Each application instance is a full {@code SpringApplication} run against
 * the same containers, so a "restart" is a real new process context on the same database.
 */
class OrderOutboxResilienceIT {

    static final MySQLContainer MYSQL = new MySQLContainer(TestcontainersConfiguration.MYSQL_IMAGE);
    static final KafkaContainer KAFKA = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);
    private static final String PRODUCT = "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33";

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void startInfrastructure() {
        MYSQL.start();
        KAFKA.start();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()));
    }

    @AfterAll
    static void stopInfrastructure() {
        KAFKA.stop();
        MYSQL.stop();
    }

    @Test
    void acceptsOrdersWhileTheBrokerIsDownAndPublishesThemWhenItReturns() throws Exception {
        try (ConfigurableApplicationContext app = start(true)) {
            awaitTopicsProvisioned();
            KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
            String orderId;
            try {
                ResponseEntity<JsonNode> created = post(port(app), "outage-" + UUID.randomUUID());
                assertThat(created.getStatusCode().value())
                        .as("writes do not depend on Kafka")
                        .isEqualTo(201);
                orderId = created.getBody().get("orderId").asString();

                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    Map<String, Object> row = outboxRow(orderId);
                    assertThat((Integer) row.get("attempts")).isGreaterThanOrEqualTo(1);
                    assertThat(row.get("last_error")).isNotNull();
                });
                assertThat(outboxRow(orderId).get("status"))
                        .as("never SENT without an ack")
                        .isNotEqualTo("SENT");
                assertThat(outboxRow(orderId).get("status")).isIn("PENDING", "IN_FLIGHT");
            } finally {
                KAFKA.getDockerClient()
                        .unpauseContainerCmd(KAFKA.getContainerId())
                        .exec();
            }

            await().atMost(Duration.ofSeconds(60))
                    .until(() -> "SENT".equals(outboxRow(orderId).get("status")));
            List<ConsumerRecord<String, String>> records = consume(orderId);
            assertThat(records).isNotEmpty();
            // a send that timed out may still be delivered later: duplicates carry the same eventId
            assertThat(records.stream().map(r -> header(r, "event-id")).distinct())
                    .hasSize(1);
        }
    }

    @Test
    void anEventCommittedBeforeARestartIsPublishedByTheNextInstance() {
        String key = "restart-" + UUID.randomUUID();
        String orderId;
        try (ConfigurableApplicationContext first = start(false)) { // relay off: the process "dies" before publishing
            ResponseEntity<JsonNode> created = post(port(first), key);
            assertThat(created.getStatusCode().value()).isEqualTo(201);
            orderId = created.getBody().get("orderId").asString();
            assertThat(outboxRow(orderId).get("status")).isEqualTo("PENDING");
        }
        // Phase 6: the HTTP request's trace context was committed with the fact, not kept in the dead process
        String stored = (String) outboxRow(orderId).get("traceparent");
        assertThat(stored).as("traceparent stored with the event").matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

        try (ConfigurableApplicationContext second = start(true)) {
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> "SENT".equals(outboxRow(orderId).get("status")));
            List<ConsumerRecord<String, String>> published = consume(orderId);
            assertThat(published).hasSize(1);
            assertThat(header(published.getFirst(), "traceparent"))
                    .as("the next instance publishes inside the original trace")
                    .startsWith(stored.substring(0, 36));

            // the idempotency key survived the restart: a client retry is a replay, not a new order
            ResponseEntity<JsonNode> retried = post(port(second), key);
            assertThat(retried.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
            assertThat(retried.getBody().get("orderId").asString()).isEqualTo(orderId);
        }
    }

    private static ConfigurableApplicationContext start(boolean relayEnabled) {
        return new SpringApplicationBuilder(OrdersServiceApplication.class)
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + MYSQL.getJdbcUrl(),
                        "--spring.datasource.username=" + MYSQL.getUsername(),
                        "--spring.datasource.password=" + MYSQL.getPassword(),
                        "--spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers(),
                        "--spring.kafka.producer.properties.max.block.ms=2000",
                        "--spring.kafka.producer.properties.request.timeout.ms=2000",
                        "--spring.kafka.producer.properties.delivery.timeout.ms=5000",
                        "--saga.messaging.outbox.relay.enabled=" + relayEnabled,
                        "--saga.messaging.outbox.relay.poll-interval=200ms",
                        "--saga.messaging.outbox.relay.send-timeout=8s",
                        "--saga.messaging.outbox.relay.lease-duration=20s",
                        "--saga.messaging.outbox.relay.initial-backoff=200ms",
                        "--saga.messaging.outbox.relay.max-backoff=1s",
                        "--saga.orders.scheduling.enabled=false");
    }

    private static int port(ConfigurableApplicationContext app) {
        return app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    private static ResponseEntity<JsonNode> post(int port, String key) {
        return RestClient.create("http://localhost:" + port)
                .post()
                .uri("/api/v1/orders")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"customerId":"resilience-it","productId":"%s","quantity":1,"paymentType":"PIX"}""".formatted(PRODUCT))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toEntity(JsonNode.class);
    }

    private static Map<String, Object> outboxRow(String orderId) {
        return jdbc.queryForMap(
                "SELECT status, attempts, last_error, traceparent FROM outbox_events WHERE aggregate_id = ?",
                bytes(UUID.fromString(orderId)));
    }

    private static void awaitTopicsProvisioned() {
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            await().atMost(Duration.ofSeconds(30))
                    .until(() ->
                            admin.listTopics().names().get(5, TimeUnit.SECONDS).contains("orders.created"));
        }
    }

    private static List<ConsumerRecord<String, String>> consume(String key) {
        List<ConsumerRecord<String, String>> matching = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class))) {
            consumer.subscribe(List.of("orders.created"));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (matching.isEmpty() && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.equals(r.key())) {
                        matching.add(r);
                    }
                });
            }
            consumer.poll(Duration.ofSeconds(2)).forEach(r -> {
                if (key.equals(r.key())) {
                    matching.add(r);
                }
            });
        }
        return matching;
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }
}
