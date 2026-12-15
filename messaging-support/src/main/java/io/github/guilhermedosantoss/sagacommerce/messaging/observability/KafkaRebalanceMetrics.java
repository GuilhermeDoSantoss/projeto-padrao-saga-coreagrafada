package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Collection;
import java.util.Objects;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;

/**
 * Counts partition assignments and revocations of the service's consumers ({@code saga.kafka.rebalances{event}}).
 * A steady stream of rebalances means consumers keep leaving the group (slow processing, restarts) and shows up as
 * lag. Only the event kind is a tag: groups, topics and partitions are in the logs.
 */
public final class KafkaRebalanceMetrics implements ConsumerAwareRebalanceListener {

    private final Counter assigned;
    private final Counter revoked;
    private final Counter lost;

    public KafkaRebalanceMetrics(MeterRegistry meters) {
        Objects.requireNonNull(meters, "meters");
        this.assigned = counter(meters, "assigned");
        this.revoked = counter(meters, "revoked");
        this.lost = counter(meters, "lost");
    }

    private static Counter counter(MeterRegistry meters, String event) {
        return Counter.builder("saga.kafka.rebalances")
                .description("Partition assignment changes of this service's consumers")
                .tag("event", event)
                .register(meters);
    }

    @Override
    public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        if (!partitions.isEmpty()) {
            assigned.increment();
        }
    }

    @Override
    public void onPartitionsRevokedAfterCommit(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        if (!partitions.isEmpty()) {
            revoked.increment();
        }
    }

    @Override
    public void onPartitionsLost(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        if (!partitions.isEmpty()) {
            lost.increment();
        }
    }
}
