package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;

/**
 * Desired configuration of a Kafka topic owned by a service.
 *
 * @param name topic name (lowercase letters, digits, '.', '-' and '_')
 * @param partitions number of partitions
 * @param replicationFactor replication factor
 * @param retention log retention
 * @param minInsyncReplicas {@code min.insync.replicas}; between 1 and the replication factor
 */
public record TopicSpec(
        String name, int partitions, short replicationFactor, Duration retention, int minInsyncReplicas) {

    private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9._-]{1,249}");

    public TopicSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(retention, "retention");
        if (!VALID_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("invalid topic name: '" + name + "'");
        }
        if (partitions < 1) {
            throw new IllegalArgumentException(name + ": partitions must be >= 1");
        }
        if (replicationFactor < 1) {
            throw new IllegalArgumentException(name + ": replicationFactor must be >= 1");
        }
        if (retention.isZero() || retention.isNegative()) {
            throw new IllegalArgumentException(name + ": retention must be positive");
        }
        if (minInsyncReplicas < 1 || minInsyncReplicas > replicationFactor) {
            throw new IllegalArgumentException(
                    name + ": minInsyncReplicas must be between 1 and replicationFactor");
        }
    }

    /** Topic-level configuration entries applied on creation. */
    public Map<String, String> configs() {
        return Map.of(
                TopicConfig.RETENTION_MS_CONFIG, Long.toString(retention.toMillis()),
                TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, Integer.toString(minInsyncReplicas));
    }

    NewTopic toNewTopic() {
        return new NewTopic(name, partitions, replicationFactor).configs(configs());
    }
}
