package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Topics owned (declared and provisioned) by the current service (decision D9: the owner declares
 * its topics; broker auto-creation stays disabled).
 *
 * <pre>
 * saga.messaging.topics:
 *   defaults: { partitions: 3, replication-factor: 1, retention: 7d, min-insync-replicas: 1 }
 *   owned:
 *     - name: orders.created
 *     - name: orders.created.inventory-service.dlt   # overrides are optional
 *       partitions: 1
 *       retention: 14d
 * </pre>
 *
 * @param defaults values applied to every owned topic unless overridden
 * @param owned topics this service owns
 * @param provisioning retry policy used while the broker is unavailable
 */
@ConfigurationProperties(prefix = "saga.messaging.topics")
public record TopicsProperties(
        @DefaultValue Defaults defaults, List<TopicDefinition> owned, @DefaultValue Provisioning provisioning) {

    public TopicsProperties {
        owned = owned == null ? List.of() : List.copyOf(owned);
    }

    /** Resolves every owned topic against the defaults and validates the result. */
    public List<TopicSpec> resolve() {
        List<TopicSpec> specs = new ArrayList<>(owned.size());
        Set<String> names = new HashSet<>();
        for (TopicDefinition definition : owned) {
            TopicSpec spec = definition.resolve(defaults);
            if (!names.add(spec.name())) {
                throw new IllegalStateException("topic declared more than once: " + spec.name());
            }
            specs.add(spec);
        }
        return List.copyOf(specs);
    }

    /** Defaults for owned topics. */
    public record Defaults(
            @DefaultValue("3") int partitions,
            @DefaultValue("1") short replicationFactor,
            @DefaultValue("7d") Duration retention,
            @DefaultValue("1") int minInsyncReplicas) {}

    /** One owned topic; {@code null} fields fall back to {@link Defaults}. */
    public record TopicDefinition(
            String name,
            Integer partitions,
            Short replicationFactor,
            Duration retention,
            Integer minInsyncReplicas) {

        TopicSpec resolve(Defaults defaults) {
            Objects.requireNonNull(name, "every owned topic needs a name");
            return new TopicSpec(
                    name,
                    partitions != null ? partitions : defaults.partitions(),
                    replicationFactor != null ? replicationFactor : defaults.replicationFactor(),
                    retention != null ? retention : defaults.retention(),
                    minInsyncReplicas != null ? minInsyncReplicas : defaults.minInsyncReplicas());
        }
    }

    /** Retry policy for provisioning while the broker is unreachable. */
    public record Provisioning(
            @DefaultValue("1s") Duration initialBackoff, @DefaultValue("60s") Duration maxBackoff) {}
}
