package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class TopicsPropertiesTest {

    @Test
    void appliesDefaultsAndPerTopicOverrides() {
        TopicsProperties properties = bind(Map.of(
                "saga.messaging.topics.owned[0].name", "orders.created",
                "saga.messaging.topics.owned[1].name", "orders.created.inventory-service.dlt",
                "saga.messaging.topics.owned[1].partitions", "1",
                "saga.messaging.topics.owned[1].retention", "14d"));

        assertThat(properties.resolve())
                .containsExactly(
                        new TopicSpec("orders.created", 3, (short) 1, Duration.ofDays(7), 1),
                        new TopicSpec("orders.created.inventory-service.dlt", 1, (short) 1, Duration.ofDays(14), 1));
        assertThat(properties.provisioning().initialBackoff()).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.provisioning().maxBackoff()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void resolvesToNoTopicsWhenNothingIsOwned() {
        assertThat(bind(Map.of("saga.messaging.topics.defaults.partitions", "3"))
                        .resolve())
                .isEmpty();
    }

    @Test
    void rejectsTopicsDeclaredTwice() {
        TopicsProperties properties = bind(Map.of(
                "saga.messaging.topics.owned[0].name", "orders.created",
                "saga.messaging.topics.owned[1].name", "orders.created"));

        assertThatIllegalStateException().isThrownBy(properties::resolve).withMessageContaining("orders.created");
    }

    private static TopicsProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source))
                .bindOrCreate("saga.messaging.topics", TopicsProperties.class);
    }
}
