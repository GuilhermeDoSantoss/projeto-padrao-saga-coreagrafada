package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * Health component {@code outboxRelay}: DOWN once the relay was stopped by a fatal JVM error, so that the
 * failure is visible and a liveness probe can restart the process. UP while it runs, and UP with
 * {@code relay=disabled} in services that only write to the outbox.
 */
public final class OutboxRelayHealthIndicator implements HealthIndicator {

    private final OutboxRelayScheduler scheduler;

    /** @param scheduler the relay scheduler, or {@code null} when the relay is disabled */
    public OutboxRelayHealthIndicator(OutboxRelayScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public Health health() {
        if (scheduler == null) {
            return Health.up().withDetail("relay", "disabled").build();
        }
        return scheduler
                .fatalError()
                .map(error -> Health.down()
                        .withDetail("error", error.getClass().getName())
                        .build())
                .orElseGet(() -> Health.up().build());
    }
}
