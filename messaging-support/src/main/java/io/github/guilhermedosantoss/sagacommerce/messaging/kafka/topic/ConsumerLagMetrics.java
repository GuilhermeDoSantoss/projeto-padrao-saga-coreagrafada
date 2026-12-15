package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Consumer lag of each subscription of the service, read from the broker (ADR-010): {@code saga.consumer.lag{
 * consumer_group,topic}} is the sum over the topic's partitions of {@code end offset - committed offset} of the group.
 *
 * <p>Semantics: it counts records <em>not yet committed</em> by the group, which includes the record being processed
 * and records waiting for a retry. Because it is read from the broker's committed offsets, it keeps growing while
 * the service is down or its consumer is stuck, unlike the client's own {@code records-lag} metric, which disappears
 * with the consumer. A partition the group never committed counts from its earliest retained offset, matching {@code
 * auto-offset-reset: earliest}. On a broker error the gauges keep their last value and the failure is logged once.
 *
 * <p>Subscriptions are discovered from the listener containers when the gauges are refreshed, so they appear a few
 * seconds after startup. Groups and topics are a fixed, small set per service (bounded cardinality).
 */
public final class ConsumerLagMetrics {

    private static final Logger log = LoggerFactory.getLogger(ConsumerLagMetrics.class);
    // short: the refresh shares the service's scheduler pool with the purges, the reconciliation and the payment worker
    private static final long TIMEOUT_SECONDS = 5;

    private final Admin admin;
    private final Supplier<Map<String, Set<String>>> subscriptions;
    private final Consumer<Subscription> gauges;
    private final Map<Subscription, Long> lag = new ConcurrentHashMap<>();
    private final Set<Subscription> unreadable = ConcurrentHashMap.newKeySet();

    /**
     * @param subscriptions consumer group id to subscribed topics, read on every refresh
     * @param meters registry of the gauges, or {@code null} to only compute them
     */
    public ConsumerLagMetrics(Admin admin, Supplier<Map<String, Set<String>>> subscriptions, MeterRegistry meters) {
        this.admin = Objects.requireNonNull(admin, "admin");
        this.subscriptions = Objects.requireNonNull(subscriptions, "subscriptions");
        this.gauges = meters == null
                ? subscription -> {}
                : subscription -> Gauge.builder("saga.consumer.lag", () -> lag.getOrDefault(subscription, 0L))
                        .description("Records of a subscribed topic not yet committed by the consumer group")
                        .tag("consumer_group", subscription.group())
                        .tag("topic", subscription.topic())
                        .register(meters);
    }

    @Scheduled(initialDelayString = "15s", fixedDelayString = "${saga.messaging.consumer-lag.interval:15s}")
    void refresh() {
        for (Map.Entry<String, Set<String>> entry : subscriptions.get().entrySet()) {
            for (String topic : entry.getValue()) {
                Subscription subscription = new Subscription(entry.getKey(), topic);
                try {
                    long value = compute(entry.getKey(), topic);
                    if (lag.put(subscription, value) == null) {
                        gauges.accept(subscription);
                    }
                    unreadable.remove(subscription);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt(); // shutting down: keep the flag and stop
                    return;
                } catch (Exception ex) {
                    // one unreadable subscription does not stop the others; say so once per outage
                    if (unreadable.add(subscription)) {
                        log.warn(
                                "Cannot read the lag of {} on {} (the gauge keeps its last value): {}",
                                subscription.group(),
                                topic,
                                ex.toString());
                    }
                }
            }
        }
    }

    /** Last computed lag per {@code group|topic}. */
    public Map<String, Long> snapshot() {
        Map<String, Long> copy = new HashMap<>();
        lag.forEach((subscription, value) -> copy.put(subscription.group() + "|" + subscription.topic(), value));
        return copy;
    }

    long compute(String group, String topic) throws Exception {
        List<TopicPartition> partitions = admin
                .describeTopics(List.of(topic))
                .allTopicNames()
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .get(topic)
                .partitions()
                .stream()
                .map(p -> new TopicPartition(topic, p.partition()))
                .toList();
        Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(group)
                .partitionsToOffsetAndMetadata()
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        var latest = admin.listOffsets(partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
                .all()
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        var earliest = admin.listOffsets(
                        partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.earliest())))
                .all()
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        long total = 0;
        for (TopicPartition partition : partitions) {
            OffsetAndMetadata offset = committed.get(partition);
            long position =
                    offset != null ? offset.offset() : earliest.get(partition).offset();
            total += Math.max(0, latest.get(partition).offset() - position);
        }
        return total;
    }

    private record Subscription(String group, String topic) {}
}
