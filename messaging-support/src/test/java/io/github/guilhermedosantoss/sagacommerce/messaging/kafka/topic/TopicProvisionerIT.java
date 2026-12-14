package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.TopicProvisioningException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

@Testcontainers
class TopicProvisionerIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    private static Admin admin;
    private static TopicProvisioner provisioner;

    @BeforeAll
    static void connect() {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
        provisioner = new TopicProvisioner(admin, Duration.ofSeconds(10));
    }

    @AfterAll
    static void close() {
        admin.close();
    }

    @Test
    void createsMissingTopicsWithTheDesiredConfiguration() throws Exception {
        var spec = new TopicSpec("it.created", 3, (short) 1, Duration.ofDays(7), 1);

        ProvisioningReport report = provisioner.provision(List.of(spec));

        assertThat(report.created()).containsExactly("it.created");
        assertThat(report.drift()).isEmpty();
        var description =
                admin.describeTopics(List.of("it.created")).allTopicNames().get(10, TimeUnit.SECONDS);
        assertThat(description.get("it.created").partitions()).hasSize(3);
        Config config = admin.describeConfigs(List.of(new ConfigResource(ConfigResource.Type.TOPIC, "it.created")))
                .all()
                .get(10, TimeUnit.SECONDS)
                .values()
                .iterator()
                .next();
        assertThat(config.get("retention.ms").value()).isEqualTo("604800000");
        assertThat(config.get("min.insync.replicas").value()).isEqualTo("1");
    }

    @Test
    void isIdempotentWhenTopicsAlreadyExist() {
        var spec = new TopicSpec("it.idempotent", 3, (short) 1, Duration.ofDays(7), 1);
        provisioner.provision(List.of(spec));

        ProvisioningReport second = provisioner.provision(List.of(spec));

        assertThat(second.created()).isEmpty();
        assertThat(second.alreadyPresent()).containsExactly("it.idempotent");
    }

    @Test
    void reportsDriftWithoutModifyingAnExistingTopic() throws Exception {
        admin.createTopics(Set.of(new NewTopic("it.drift", 1, (short) 1))).all().get(10, TimeUnit.SECONDS);

        ProvisioningReport report =
                provisioner.provision(List.of(new TopicSpec("it.drift", 3, (short) 1, Duration.ofDays(7), 1)));

        assertThat(report.drift()).singleElement().asString().contains("it.drift", "expected 3 partitions");
        var description =
                admin.describeTopics(List.of("it.drift")).allTopicNames().get(10, TimeUnit.SECONDS);
        assertThat(description.get("it.drift").partitions()).hasSize(1);
    }

    @Test
    void failsFastWithARetryableErrorWhenTheBrokerIsUnreachable() {
        try (Admin unreachable = Admin.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1",
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 1500,
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 1000))) {
            var offline = new TopicProvisioner(unreachable, Duration.ofSeconds(2));
            var spec = new TopicSpec("it.offline", 1, (short) 1, Duration.ofDays(1), 1);

            assertThatThrownBy(() -> offline.provision(List.of(spec))).isInstanceOf(TopicProvisioningException.class);
        }
    }
}
