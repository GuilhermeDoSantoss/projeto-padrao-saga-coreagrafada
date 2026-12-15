package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Records retained in each dead-letter topic this service owns ({@code saga.dlt.records{topic}}). Nothing consumes a
 * DLT, so the number only grows until retention: an increase means a new parked event. Which ones still need a
 * replay is answered by the operator tool ({@code ops-cli list}, ADR-017), which reads the replay audit.
 */
public final class DeadLetterTopicMetrics {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterTopicMetrics.class);

    private final Admin admin;
    private final List<String> deadLetterTopics;
    private final Map<String, Long> retained = new ConcurrentHashMap<>();
    private final Set<String> unreadable = ConcurrentHashMap.newKeySet();

    public DeadLetterTopicMetrics(Admin admin, TopicsProperties topics, MeterRegistry meters) {
        this.admin = Objects.requireNonNull(admin, "admin");
        this.deadLetterTopics = topics.resolve().stream()
                .map(TopicSpec::name)
                .filter(name -> name.endsWith(".dlt"))
                .toList();
        deadLetterTopics.forEach(topic -> {
            retained.put(topic, 0L);
            if (meters != null) {
                Gauge.builder("saga.dlt.records", () -> retained.get(topic))
                        .tag("topic", topic)
                        .description("Records retained in a dead-letter topic of this service")
                        .register(meters);
            }
        });
    }

    @Scheduled(initialDelayString = "30s", fixedDelayString = "${saga.messaging.dlt.metrics-interval:60s}")
    void refresh() {
        for (String topic : deadLetterTopics) {
            try {
                long now = count(topic);
                Long before = retained.put(topic, now);
                if (before != null && now > before) {
                    log.warn(
                            "{} new record(s) parked in {} (total {}); inspect with: ops-cli list {}",
                            now - before,
                            topic,
                            now,
                            topic);
                }
                unreadable.remove(topic);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt(); // shutting down: keep the flag and stop
                return;
            } catch (Exception ex) {
                // the gauge keeps its last value; say so once per outage instead of on every run
                if (unreadable.add(topic)) {
                    log.warn("Cannot count {} (the gauge keeps its last value): {}", topic, ex.toString());
                }
            }
        }
    }

    public Map<String, Long> snapshot() {
        return Map.copyOf(retained);
    }

    long count(String topic) throws Exception {
        List<TopicPartition> partitions = admin
                .describeTopics(List.of(topic))
                .allTopicNames()
                .get(10, TimeUnit.SECONDS)
                .get(topic)
                .partitions()
                .stream()
                .map(p -> new TopicPartition(topic, p.partition()))
                .toList();
        var earliest = admin.listOffsets(
                        partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.earliest())))
                .all()
                .get(10, TimeUnit.SECONDS);
        var latest = admin.listOffsets(partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
                .all()
                .get(10, TimeUnit.SECONDS);
        return partitions.stream()
                .mapToLong(p -> latest.get(p).offset() - earliest.get(p).offset())
                .sum();
    }
}
