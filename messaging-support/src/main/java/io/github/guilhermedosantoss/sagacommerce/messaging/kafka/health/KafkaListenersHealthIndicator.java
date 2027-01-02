package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.ApplicationListener;
import org.springframework.kafka.event.ConsumerStartedEvent;
import org.springframework.kafka.event.ConsumerStoppedEvent;
import org.springframework.kafka.event.ConsumerStoppedEvent.Reason;
import org.springframework.kafka.event.KafkaEvent;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Health component {@code kafkaListeners}: DOWN once a consumer stopped for good for any reason other than a normal
 * shutdown. Spring Kafka stops a listener container permanently when the listener throws a JVM {@code Error} (for
 * example {@code OutOfMemoryError}): the subscription would then stay abandoned behind a healthy-looking service. In
 * the liveness group, the orchestrator restarts the process, and the uncommitted record is delivered again.
 *
 * <p>A broker that is down does not stop the consumers (they keep polling), so it never turns this component DOWN.
 */
public final class KafkaListenersHealthIndicator implements HealthIndicator, ApplicationListener<KafkaEvent> {

    private final Map<String, Reason> stopped = new ConcurrentHashMap<>();

    @Override
    public void onApplicationEvent(KafkaEvent event) {
        if (event instanceof ConsumerStoppedEvent stop && stop.getReason() != Reason.NORMAL) {
            stopped.put(listenerOf(event), stop.getReason());
        } else if (event instanceof ConsumerStartedEvent) {
            stopped.remove(listenerOf(event));
        }
    }

    @Override
    public Health health() {
        return stopped.isEmpty()
                ? Health.up().build()
                : Health.down().withDetail("stopped", Map.copyOf(stopped)).build();
    }

    private static String listenerOf(KafkaEvent event) {
        return event.getSource(MessageListenerContainer.class).getListenerId();
    }
}
