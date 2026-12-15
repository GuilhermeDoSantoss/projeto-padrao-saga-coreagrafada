package io.github.guilhermedosantoss.sagacommerce.payments;

import static io.github.guilhermedosantoss.sagacommerce.payments.PaymentsIntegrationTest.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

/** Foundation gate for payments-service: migrations, constraints, health, topics and client settings. */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PaymentsServiceFoundationIT {

    @LocalServerPort
    private int port;

    /** Actuator answers only here, never on {@link #port} (PEND-F6-03). */
    @LocalManagementPort
    private int managementPort;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Admin sagaKafkaAdminClient;

    @Autowired
    private ProducerFactory<?, ?> producerFactory;

    @Autowired
    private ConsumerFactory<?, ?> consumerFactory;

    @Autowired
    private Environment environment;

    @Autowired
    private org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler taskScheduler;

    @Test
    void scheduledJobsDoNotQueueBehindOneThread() {
        // the payment worker shares this scheduler with the purges, the reconciliation and the DLT gauges (Phase 5)
        assertThat(taskScheduler.getPoolSize()).isGreaterThanOrEqualTo(4);
        assertThat(taskScheduler.getThreadNamePrefix()).isEqualTo("payments-scheduling-");
    }

    @Test
    void liquibaseAppliesTheSchemaInOrder() {
        List<String> changeSets =
                jdbc.queryForList("SELECT id FROM DATABASECHANGELOG ORDER BY orderexecuted", String.class);

        assertThat(changeSets)
                .containsExactly(
                        "payments-0001-create-outbox-events",
                        "payments-0002-create-processed-messages",
                        "payments-0003-create-payments",
                        "payments-0004-create-payment-attempts",
                        "payments-0005-create-simulated-provider",
                        "payments-0006-add-outbox-purge-index",
                        "payments-0007-add-payment-traceparent",
                        "payments-0008-add-finalized-payments-index",
                        "payments-0009-add-outbox-unclassified-failures");
    }

    @Test
    void outboxAcceptsAValidPendingEvent() {
        insertOutbox(UUID.randomUUID(), "PENDING", null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE status = 'PENDING'", Integer.class))
                .isPositive();
    }

    @Test
    void outboxRejectsAnUnknownStatus() {
        assertThatThrownBy(() -> insertOutbox(UUID.randomUUID(), "DONE", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_outbox_events_status");
    }

    @Test
    void outboxRequiresALeaseWhileInFlight() {
        assertThatThrownBy(() -> insertOutbox(UUID.randomUUID(), "IN_FLIGHT", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_outbox_events_in_flight_has_lease");
    }

    @Test
    void inboxRejectsADuplicateDeliveryOfTheSameEvent() {
        UUID eventId = UUID.randomUUID();
        insertInbox("payments-service.inventory.reserved", eventId);

        assertThatThrownBy(() -> insertInbox("payments-service.inventory.reserved", eventId))
                .isInstanceOf(DuplicateKeyException.class);
        insertInbox("payments-service.any-other-consumer", eventId); // same event, other consumer: allowed
    }

    @Test
    void healthLivenessAndReadinessAreUp() {
        RestClient client = RestClient.create("http://localhost:" + managementPort);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ResponseEntity<Map> health = get(client, "/actuator/health");
            assertThat(health.getStatusCode().value()).isEqualTo(200);
            assertThat(componentStatus(health, "db")).isEqualTo("UP");
            assertThat(componentStatus(health, "kafkaBroker")).isEqualTo("UP");
            assertThat(componentStatus(health, "kafkaTopics")).isEqualTo("UP");
        });
        assertThat(get(client, "/actuator/health/liveness").getStatusCode().value())
                .isEqualTo(200);
        assertThat(get(client, "/actuator/health/readiness").getStatusCode().value())
                .isEqualTo(200);
    }

    @Test
    void ownedTopicsAreProvisionedWithTheAgreedConfiguration() throws Exception {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var topics = sagaKafkaAdminClient
                    .describeTopics(List.of("payments.authorized", "payments.denied"))
                    .allTopicNames()
                    .get(5, TimeUnit.SECONDS);
            assertThat(topics.values())
                    .allSatisfy(topic -> assertThat(topic.partitions()).hasSize(3));
            var dlt = sagaKafkaAdminClient
                    .describeTopics(List.of("inventory.reserved.payments-service.dlt"))
                    .allTopicNames()
                    .get(5, TimeUnit.SECONDS);
            assertThat(dlt.values())
                    .allSatisfy(topic -> assertThat(topic.partitions()).hasSize(1));
        });
        Config config = sagaKafkaAdminClient
                .describeConfigs(List.of(new ConfigResource(ConfigResource.Type.TOPIC, "payments.authorized")))
                .all()
                .get(5, TimeUnit.SECONDS)
                .values()
                .iterator()
                .next();
        assertThat(config.get("retention.ms").value()).isEqualTo("604800000");
    }

    @Test
    void kafkaClientsUseReliableDefaults() {
        assertThat(producerFactory.getConfigurationProperties())
                .containsEntry("acks", "all")
                .containsEntry("enable.idempotence", "true");
        assertThat(consumerFactory.getConfigurationProperties())
                .containsEntry("enable.auto.commit", false)
                .containsEntry("isolation.level", "read_committed");
    }

    @Test
    void connectionsUseReadCommittedAndLiquibaseTelemetryIsOff() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
        }
        assertThat(environment.getProperty("spring.liquibase.analytics-enabled", Boolean.class))
                .isFalse();
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db");
    }

    private void insertOutbox(UUID id, String status, String leaseOwner) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, topic, message_key,
                    schema_version, payload, correlation_id, status, next_attempt_at, lease_owner, created_at)
                VALUES (?, 'Payment', ?, 'payments.authorized', 'payments.authorized', ?, 1, '{"eventId":"test"}', ?, ?, ?, ?, ?)
                """, bytes(id), bytes(id), id.toString(), bytes(id), status, now, leaseOwner, now);
    }

    private void insertInbox(String consumer, UUID eventId) {
        jdbc.update("""
                INSERT INTO processed_messages (consumer_name, event_id, event_type, order_id, outcome, processed_at)
                VALUES (?, ?, 'inventory.reserved', ?, 'APPLIED', ?)
                """, consumer, bytes(eventId), bytes(UUID.randomUUID()), Timestamp.from(Instant.now()));
    }

    @SuppressWarnings("rawtypes")
    @Test
    void prometheusIsExposedNextToHealthAndInfoAndNothingElse() {
        RestClient client = RestClient.create("http://localhost:" + managementPort);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ResponseEntity<String> scrape =
                    client.get().uri("/actuator/prometheus").retrieve().toEntity(String.class);
            assertThat(scrape.getStatusCode().value()).isEqualTo(200);
            assertThat(scrape.getBody())
                    .contains("jvm_memory_used_bytes")
                    .contains("saga_outbox_events")
                    .contains("application=\"payments-service\"");
        });
        // Phase 6 (ADR-015): no other actuator endpoint is reachable over HTTP
        for (String endpoint : List.of("/actuator/env", "/actuator/beans", "/actuator/metrics", "/actuator/loggers")) {
            assertThat(get(client, endpoint).getStatusCode().value())
                    .as(endpoint)
                    .isEqualTo(404);
        }
        // PEND-F6-03: the API port serves no actuator endpoint at all
        RestClient api = RestClient.create("http://localhost:" + port);
        for (String endpoint : List.of("/actuator/health", "/actuator/prometheus", "/actuator/info")) {
            assertThat(get(api, endpoint).getStatusCode().value())
                    .as("API port " + endpoint)
                    .isEqualTo(404);
        }
    }

    private static ResponseEntity<Map> get(RestClient client, String path) {
        return client.get()
                .uri(path)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toEntity(Map.class);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object componentStatus(ResponseEntity<Map> health, String component) {
        Map<String, Map<String, Object>> components =
                (Map<String, Map<String, Object>>) health.getBody().get("components");
        return components.get(component).get("status");
    }
}
