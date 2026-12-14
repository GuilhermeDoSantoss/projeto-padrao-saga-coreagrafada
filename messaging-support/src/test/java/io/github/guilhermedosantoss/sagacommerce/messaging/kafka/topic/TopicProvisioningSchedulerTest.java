package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.TopicProvisioningException;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler.Phase;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.ExponentialBackoff;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TopicProvisioningSchedulerTest {

    private static final List<TopicSpec> SPECS =
            List.of(new TopicSpec("orders.created", 3, (short) 1, Duration.ofDays(7), 1));
    private static final ExponentialBackoff FAST_BACKOFF =
            new ExponentialBackoff(Duration.ofMillis(10), Duration.ofMillis(50));

    private final TopicProvisioner provisioner = mock(TopicProvisioner.class);
    private TopicProvisioningScheduler scheduler;

    @AfterEach
    void stop() {
        if (scheduler != null) {
            scheduler.destroy();
        }
    }

    @Test
    void retriesWhileTheBrokerIsUnavailableAndThenReportsProvisioned() {
        var report = new ProvisioningReport(List.of("orders.created"), List.of(), List.of());
        when(provisioner.provision(anyList()))
                .thenThrow(new TopicProvisioningException("broker down", null))
                .thenThrow(new TopicProvisioningException("broker down", null))
                .thenReturn(report);
        scheduler = new TopicProvisioningScheduler(provisioner, SPECS, FAST_BACKOFF);

        scheduler.start();

        await().atMost(Duration.ofSeconds(5)).until(() -> scheduler.state().phase() == Phase.PROVISIONED);
        assertThat(scheduler.state().attempts()).isEqualTo(3);
        assertThat(scheduler.state().report()).isEqualTo(report);
        verify(provisioner, times(3)).provision(SPECS);
    }

    @Test
    void exposesTheLastErrorWhileRetrying() {
        when(provisioner.provision(anyList())).thenThrow(new TopicProvisioningException("broker down", null));
        scheduler = new TopicProvisioningScheduler(
                provisioner, SPECS, new ExponentialBackoff(Duration.ofSeconds(30), Duration.ofSeconds(30)));

        scheduler.start();

        await().atMost(Duration.ofSeconds(5)).until(() -> scheduler.state().phase() == Phase.RETRYING);
        assertThat(scheduler.state().lastError()).isEqualTo("broker down");
        assertThat(scheduler.state().attempts()).isEqualTo(1);
    }

    @Test
    void startingTwiceRunsASingleProvisioningLoop() {
        when(provisioner.provision(anyList())).thenReturn(new ProvisioningReport(List.of(), List.of(), List.of()));
        scheduler = new TopicProvisioningScheduler(provisioner, SPECS, FAST_BACKOFF);

        scheduler.start();
        scheduler.start();

        await().atMost(Duration.ofSeconds(5)).until(() -> scheduler.state().phase() == Phase.PROVISIONED);
        verify(provisioner, times(1)).provision(SPECS);
    }
}
