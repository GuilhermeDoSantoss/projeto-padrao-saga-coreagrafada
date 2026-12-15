package io.github.guilhermedosantoss.sagacommerce.orders;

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
import org.testcontainers.mysql.MySQLContainer;

/**
 * Real MySQL and Kafka for integration tests; same image tags as the Docker Compose stack. As in the
 * stack, the broker never creates topics on its own (ADR-004): the four upstream topics Orders consumes
 * are created here, the way their producers will provision them.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String MYSQL_IMAGE = "mysql:8.4.13";
    public static final String KAFKA_IMAGE = "apache/kafka:4.3.2";
    public static final List<String> UPSTREAM_TOPICS =
            List.of("inventory.insufficient-stock", "inventory.released", "payments.authorized", "payments.denied");

    @Bean
    @ServiceConnection
    MySQLContainer mysqlContainer() {
        return new MySQLContainer(MYSQL_IMAGE);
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
