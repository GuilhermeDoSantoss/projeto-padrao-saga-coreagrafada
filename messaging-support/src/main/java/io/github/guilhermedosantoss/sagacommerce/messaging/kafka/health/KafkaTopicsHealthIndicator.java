package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler.Phase;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler.State;
import java.util.Objects;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/** Reports whether the topics owned by this service have been provisioned. */
public final class KafkaTopicsHealthIndicator implements HealthIndicator {

    private final TopicProvisioningScheduler scheduler;

    public KafkaTopicsHealthIndicator(TopicProvisioningScheduler scheduler) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    public Health health() {
        State state = scheduler.state();
        Health.Builder builder = state.phase() == Phase.PROVISIONED ? Health.up() : Health.down();
        builder.withDetail("phase", state.phase()).withDetail("attempts", state.attempts());
        if (state.lastError() != null) {
            builder.withDetail("lastError", state.lastError());
        }
        if (state.report() != null && !state.report().drift().isEmpty()) {
            builder.withDetail("drift", state.report().drift());
        }
        return builder.build();
    }
}
