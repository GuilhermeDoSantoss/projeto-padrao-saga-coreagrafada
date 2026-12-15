package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReleaseStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationEventCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * E2E-05, Inventory side (ADR-005): with the broker unreachable the reservation still commits together with
 * its outbox row, the API stays ready, the relay keeps the event PENDING with backoff, and publishes it once
 * the broker is back. The broker is paused (not stopped) so it comes back on the same address.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "saga.messaging.outbox.relay.poll-interval=100ms")
class InventoryKafkaOutageIT {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE);

    static final KafkaContainer KAFKA = TestcontainersConfiguration.newKafka();

    static {
        POSTGRES.start();
        KAFKA.start();
        TestcontainersConfiguration.UpstreamTopics.create(KAFKA.getBootstrapServers());
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @LocalServerPort
    private int port;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private ReserveStockUseCase reserveStock;

    @Autowired
    private ReleaseStockReservationUseCase releaseStock;

    @Autowired
    private JdbcTemplate jdbc;

    private boolean paused;

    @AfterEach
    void resumeBroker() {
        if (paused) {
            DockerClientFactory.instance()
                    .client()
                    .unpauseContainerCmd(KAFKA.getContainerId())
                    .exec();
        }
    }

    @Test
    void aReservationDecidedWhileKafkaIsDownIsPublishedWhenItReturns() {
        RestClient client = RestClient.create("http://localhost:" + port);
        JsonNode product = client.post()
                .uri("/api/v1/products")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"Outage\",\"unitPriceCents\":5000,\"initialQuantity\":3}")
                .retrieve()
                .body(JsonNode.class);
        UUID productId = UUID.fromString(product.get("productId").asString());
        UUID order = UUID.randomUUID();

        DockerClientFactory.instance()
                .client()
                .pauseContainerCmd(KAFKA.getContainerId())
                .exec();
        paused = true;
        var outcome = reserveStock.execute(new ReserveStockCommand(
                new EventReceipt("inventory-service.orders.created", UUID.randomUUID(), "orders.created", order),
                new OrderId(order),
                new ProductId(productId),
                2,
                "demo-customer-001",
                "PIX"));

        assertThat(outcome.result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(status(RestClient.create("http://localhost:" + managementPort), "/actuator/health/readiness"))
                .isEqualTo(200);
        assertThat(status(client, "/api/v1/products/" + productId)).isEqualTo(200);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            Map<String, Object> row = outboxRow(order);
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat((Integer) row.get("attempts")).isGreaterThanOrEqualTo(1);
        });

        DockerClientFactory.instance()
                .client()
                .unpauseContainerCmd(KAFKA.getContainerId())
                .exec();
        paused = false;

        await().atMost(Duration.ofSeconds(120))
                .until(() -> "SENT".equals(outboxRow(order).get("status")));
        assertThat(outboxRow(order).get("published_at")).isNotNull();
    }

    @Test
    void aCompensationDecidedWhileKafkaIsDownIsPublishedWhenItReturns() {
        // E2E-18: the release of a denied payment is committed with its inventory.released in the outbox; the broker
        // being down delays the evidence Orders waits for, it never loses it nor releases twice
        RestClient client = RestClient.create("http://localhost:" + port);
        UUID productId = UUID.fromString(client.post()
                .uri("/api/v1/products")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"Outage release\",\"unitPriceCents\":7000,\"initialQuantity\":5}")
                .retrieve()
                .body(JsonNode.class)
                .get("productId")
                .asString());
        UUID order = UUID.randomUUID();
        var reserved = reserveStock.execute(new ReserveStockCommand(
                new EventReceipt("inventory-service.orders.created", UUID.randomUUID(), "orders.created", order),
                new OrderId(order),
                new ProductId(productId),
                2,
                "demo-customer-001",
                "CREDIT_CARD"));
        assertThat(reserved.result()).isEqualTo(TransitionResult.APPLIED);
        await().atMost(Duration.ofSeconds(60)).until(() -> "SENT"
                .equals(outboxRow(order, "inventory.reserved").get("status")));

        DockerClientFactory.instance()
                .client()
                .pauseContainerCmd(KAFKA.getContainerId())
                .exec();
        paused = true;
        ReservationEventCommand denial = new ReservationEventCommand(
                new EventReceipt("inventory-service.payments.denied", UUID.randomUUID(), "payments.denied", order),
                new OrderId(order),
                new ReservationId(reserved.reservationId()),
                UUID.randomUUID());
        assertThat(releaseStock.execute(denial).result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(balances(productId)).as("released locally at once").containsExactly(5, 0, 0);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            Map<String, Object> row = outboxRow(order, "inventory.released");
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat((Integer) row.get("attempts")).isGreaterThanOrEqualTo(1);
        });

        DockerClientFactory.instance()
                .client()
                .unpauseContainerCmd(KAFKA.getContainerId())
                .exec();
        paused = false;

        await().atMost(Duration.ofSeconds(120)).until(() -> "SENT"
                .equals(outboxRow(order, "inventory.released").get("status")));
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM outbox_events WHERE message_key = ? AND event_type = 'inventory.released'",
                        Integer.class,
                        order.toString()))
                .as("one compensation event, however long the outage")
                .isEqualTo(1);
        assertThat(balances(productId)).as("the units came back exactly once").containsExactly(5, 0, 0);
    }

    private Map<String, Object> outboxRow(UUID order) {
        return outboxRow(order, "inventory.reserved");
    }

    private Map<String, Object> outboxRow(UUID order, String eventType) {
        return jdbc.queryForMap(
                "SELECT status, attempts, published_at FROM outbox_events WHERE message_key = ? AND event_type = ?",
                order.toString(),
                eventType);
    }

    private java.util.List<Integer> balances(UUID product) {
        Map<String, Object> row =
                jdbc.queryForMap("SELECT available, reserved, sold FROM stock_levels WHERE product_id = ?", product);
        return java.util.List.of(
                ((Number) row.get("available")).intValue(),
                ((Number) row.get("reserved")).intValue(),
                ((Number) row.get("sold")).intValue());
    }

    private static int status(RestClient client, String path) {
        return client.get()
                .uri(path)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toBodilessEntity()
                .getStatusCode()
                .value();
    }
}
