package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health.KafkaBrokerHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health.KafkaTopicsHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;

class MessagingSupportAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingSupportAutoConfiguration.class));

    @Test
    void backsOffWhenSpringKafkaIsNotConfigured() {
        runner.run(context -> assertThat(context).doesNotHaveBean(TopicProvisioningScheduler.class));
    }

    @Test
    void registersProvisioningAndHealthIndicatorsWithKafka() {
        runner.withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
                .withPropertyValues(
                        "spring.kafka.bootstrap-servers=localhost:1",
                        "saga.messaging.topics.owned[0].name=orders.created")
                .run(context -> {
                    assertThat(context).hasSingleBean(Admin.class);
                    assertThat(context).hasSingleBean(TopicProvisioningScheduler.class);
                    assertThat(context).hasBean("kafkaBrokerHealthIndicator");
                    assertThat(context).hasSingleBean(KafkaBrokerHealthIndicator.class);
                    assertThat(context).hasSingleBean(KafkaTopicsHealthIndicator.class);
                });
    }

    @Test
    void producerFailuresAreLoggedWithoutRecordContents() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        KafkaProducerLoggingAutoConfiguration.class, KafkaAutoConfiguration.class))
                .withPropertyValues("spring.kafka.bootstrap-servers=localhost:1")
                .run(context -> {
                    assertThat(context).hasSingleBean(ProducerListener.class);
                    assertThat(context.getBean(ProducerListener.class))
                            .isInstanceOfSatisfying(LoggingProducerListener.class, listener -> assertThat(listener)
                                    .hasFieldOrPropertyWithValue("includeContents", false));
                });
    }

    @Test
    void adminClientUsesBoundedTimeoutsAndADedicatedClientId() {
        var config = MessagingSupportAutoConfiguration.adminClientConfig(
                Map.of("bootstrap.servers", "localhost:9092", "client.id", "orders-service"), Duration.ofSeconds(3));

        assertThat(config)
                .containsEntry("client.id", "orders-service-saga-admin")
                .containsEntry("request.timeout.ms", 3000)
                .containsEntry("default.api.timeout.ms", 3000)
                .containsEntry("bootstrap.servers", "localhost:9092");
        assertThat(MessagingSupportAutoConfiguration.adminClientConfig(Map.of(), Duration.ofSeconds(1)))
                .containsEntry("client.id", "saga-saga-admin");
    }

    @Test
    void failsStartupWhenATopicIsDeclaredTwice() {
        runner.withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
                .withPropertyValues(
                        "spring.kafka.bootstrap-servers=localhost:1",
                        "saga.messaging.topics.owned[0].name=orders.created",
                        "saga.messaging.topics.owned[1].name=orders.created")
                .run(context -> assertThat(context).hasFailed());
    }
}
