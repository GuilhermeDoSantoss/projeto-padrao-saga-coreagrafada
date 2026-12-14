package io.github.guilhermedosantoss.sagacommerce.inventory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.errors.TopicExistsException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL and Kafka for integration tests; same image tags as the Docker Compose stack. As in the
 * stack, the broker never creates topics on its own (ADR-004): the upstream topics Inventory consumes are
 * created here, the way their producers will provision them.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String POSTGRES_IMAGE = "postgres:18.7";
    public static final String KAFKA_IMAGE = "apache/kafka:4.3.2";
    public static final List<String> UPSTREAM_TOPICS = List.of("orders.created", "orders.confirmed", "payments.denied");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return newKafka();
    }

    /** Created before the listener containers start, so they subscribe to existing topics. */
    @Bean
    UpstreamTopics upstreamTopics(KafkaContainer kafkaContainer) {
        kafkaContainer.start(); // no-op when Spring Boot already started it
        return UpstreamTopics.create(kafkaContainer.getBootstrapServers());
    }

    public static KafkaContainer newKafka() {
        return new KafkaContainer(KAFKA_IMAGE).withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    }

    /** Marker bean: the upstream topics exist with the agreed partitioning (3 partitions). */
    public record UpstreamTopics(List<String> names) {

        public static UpstreamTopics create(String bootstrapServers) {
            try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
                for (String topic : UPSTREAM_TOPICS) {
                    try {
                        admin.createTopics(List.of(new NewTopic(topic, 3, (short) 1)))
                                .all()
                                .get(30, TimeUnit.SECONDS);
                    } catch (ExecutionException ex) {
                        if (!(ex.getCause() instanceof TopicExistsException)) {
                            throw new IllegalStateException("cannot create " + topic, ex);
                        }
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            } catch (TimeoutException ex) {
                throw new IllegalStateException("broker did not create the upstream topics", ex);
            }
            return new UpstreamTopics(UPSTREAM_TOPICS);
        }
    }
}
