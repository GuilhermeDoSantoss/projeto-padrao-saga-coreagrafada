package io.github.guilhermedosantoss.sagacommerce.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Design decision under test (ADR-005, blueprint §11): when Kafka goes down the service stays
 * ready (writes go to the outbox); only the Kafka health components report DOWN.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KafkaOutageIT {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer(TestcontainersConfiguration.MYSQL_IMAGE);

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @LocalServerPort
    private int port;

    @LocalManagementPort
    private int managementPort;

    @Test
    void staysReadyWhileKafkaIsDownAndReportsTheBrokerAsDown() {
        RestClient client = RestClient.create("http://localhost:" + managementPort);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(
                        get(client, "/actuator/health").getStatusCode().value())
                .isEqualTo(200));

        KAFKA.stop();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ResponseEntity<Map> health = get(client, "/actuator/health");
            assertThat(health.getStatusCode().value()).isEqualTo(503);
            assertThat(componentStatus(health, "kafkaBroker")).isEqualTo("DOWN");
            assertThat(componentStatus(health, "db")).isEqualTo("UP");
        });
        assertThat(get(client, "/actuator/health/readiness").getStatusCode().value())
                .isEqualTo(200);
        assertThat(get(client, "/actuator/health/liveness").getStatusCode().value())
                .isEqualTo(200);
    }

    @SuppressWarnings("rawtypes")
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
