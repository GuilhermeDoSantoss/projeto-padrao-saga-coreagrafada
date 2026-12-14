package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;

class TopicSpecTest {

    @Test
    void mapsToNewTopicWithRetentionAndMinInsyncReplicas() {
        NewTopic topic = new TopicSpec("orders.created", 3, (short) 1, Duration.ofDays(7), 1).toNewTopic();

        assertThat(topic.name()).isEqualTo("orders.created");
        assertThat(topic.numPartitions()).isEqualTo(3);
        assertThat(topic.replicationFactor()).isEqualTo((short) 1);
        assertThat(topic.configs())
                .containsEntry("retention.ms", "604800000")
                .containsEntry("min.insync.replicas", "1");
    }

    @Test
    void rejectsInvalidSpecifications() {
        Duration week = Duration.ofDays(7);
        assertThatIllegalArgumentException().isThrownBy(() -> new TopicSpec("Orders Created", 3, (short) 1, week, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new TopicSpec("orders.created", 0, (short) 1, week, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new TopicSpec("orders.created", 3, (short) 0, week, 1));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TopicSpec("orders.created", 3, (short) 1, Duration.ZERO, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new TopicSpec("orders.created", 3, (short) 1, week, 2));
    }
}
