package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relay meters (ADR-010). Tags are bounded: {@code topic} is one of the service's own topics and {@code outcome} one
 * of {@link OutboxRelay.Outcome}; event and order ids never become tags.
 *
 * <ul>
 *   <li>{@code saga.outbox.publications{topic,outcome}}: finalized publication attempts.
 *   <li>{@code saga.outbox.publish.delay}: time from the fact (row {@code created_at}) to the broker acknowledgement,
 *       with a percentile histogram (p50/p95 computed by Prometheus).
 * </ul>
 */
public final class OutboxRelayMetrics {

    /** Records nothing (no meter registry). */
    public static final OutboxRelayMetrics NONE = new OutboxRelayMetrics();

    private final MeterRegistry meters;
    private final Timer delay;
    private final Map<String, Counter> counters = new ConcurrentHashMap<>();

    private OutboxRelayMetrics() {
        this.meters = null;
        this.delay = null;
    }

    public OutboxRelayMetrics(MeterRegistry meters) {
        this.meters = Objects.requireNonNull(meters, "meters");
        this.delay = Timer.builder("saga.outbox.publish.delay")
                .description("Time from the business fact to the broker acknowledgement of its event")
                .publishPercentileHistogram()
                .register(meters);
    }

    void finalized(String topic, OutboxRelay.Outcome outcome) {
        if (meters == null) {
            return;
        }
        counters.computeIfAbsent(topic + '|' + outcome, key -> Counter.builder("saga.outbox.publications")
                        .description("Outbox publication attempts by result")
                        .tag("topic", topic)
                        .tag("outcome", outcome.name())
                        .register(meters))
                .increment();
    }

    void published(Duration sinceFact) {
        if (delay != null && !sinceFact.isNegative()) {
            delay.record(sinceFact);
        }
    }
}
