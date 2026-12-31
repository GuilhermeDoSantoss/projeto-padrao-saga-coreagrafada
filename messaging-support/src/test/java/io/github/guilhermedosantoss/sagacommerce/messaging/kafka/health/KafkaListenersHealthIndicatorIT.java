package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.event.KafkaEvent;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListener;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/** A consumer that died is visible; one that is running, was stopped on purpose or was restarted is healthy. */
@Testcontainers
class KafkaListenersHealthIndicatorIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    private final KafkaListenersHealthIndicator indicator = new KafkaListenersHealthIndicator();
    private final Set<String> seen = ConcurrentHashMap.newKeySet();

    @Test
    void aConsumerKilledByAJvmErrorIsDownUntilItIsStartedAgain() {
        String topic = "health-" + UUID.randomUUID();
        var container = container(topic, value -> {
            seen.add(value);
            if (value.equals("poison") && indicator.health().getStatus().equals(Status.UP) && seen.add("thrown")) {
                throw new NoClassDefFoundError("simulated fatal error");
            }
        });
        try {
            container.start();
            send(topic, "ok");
            await().atMost(Duration.ofSeconds(30)).until(() -> seen.contains("ok"));
            assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);

            send(topic, "poison");

            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(
                            () -> assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN));
            assertThat(indicator.health().getDetails().get("stopped"))
                    .asString()
                    .contains("health-test", "ERROR");

            container.start(); // what a restart of the process does
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(
                            () -> assertThat(indicator.health().getStatus()).isEqualTo(Status.UP));
        } finally {
            container.stop();
        }
    }

    @Test
    void aNormalStopIsNotAFailure() {
        String topic = "health-" + UUID.randomUUID();
        var container = container(topic, seen::add);
        container.start();
        send(topic, "ok");
        await().atMost(Duration.ofSeconds(30)).until(() -> seen.contains("ok"));

        container.stop();

        assertThat(container.isRunning()).isFalse();
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
    }

    private ConcurrentMessageListenerContainer<String, String> container(
            String topic, java.util.function.Consumer<String> listener) {
        ContainerProperties properties = new ContainerProperties(topic);
        properties.setGroupId("health-" + UUID.randomUUID());
        properties.setMessageListener((MessageListener<String, String>) r -> listener.accept(r.value()));
        var container = new ConcurrentMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<String, String>(Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        KAFKA.getBootstrapServers(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class)),
                properties);
        container.setBeanName("health-test");
        container.setApplicationEventPublisher(event -> {
            if (event instanceof KafkaEvent kafkaEvent) {
                indicator.onApplicationEvent(kafkaEvent);
            }
        });
        return container;
    }

    private static void send(String topic, String value) {
        var producers = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        try {
            new KafkaTemplate<>(producers).send(topic, value).join();
        } finally {
            producers.destroy();
        }
    }
}
