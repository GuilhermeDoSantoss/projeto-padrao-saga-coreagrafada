package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler.Phase;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.ExponentialBackoff;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

class KafkaTopicsHealthIndicatorTest {

    private final TopicProvisioner provisioner = mock(TopicProvisioner.class);
    private final TopicProvisioningScheduler scheduler = new TopicProvisioningScheduler(
            provisioner, List.of(), new ExponentialBackoff(Duration.ofMillis(10), Duration.ofMillis(10)));
    private final KafkaTopicsHealthIndicator indicator = new KafkaTopicsHealthIndicator(scheduler);

    @Test
    void isDownUntilTopicsAreProvisioned() {
        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(indicator.health().getDetails()).containsEntry("phase", Phase.PENDING);
    }

    @Test
    void isUpAndExposesDriftOnceProvisioned() {
        when(provisioner.provision(anyList()))
                .thenReturn(
                        new ProvisioningReport(List.of(), List.of("orders.created"), List.of("orders.created: drift")));

        scheduler.start();
        await().atMost(Duration.ofSeconds(5)).until(() -> scheduler.state().phase() == Phase.PROVISIONED);

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails()).containsEntry("drift", List.of("orders.created: drift"));
        scheduler.destroy();
    }
}
