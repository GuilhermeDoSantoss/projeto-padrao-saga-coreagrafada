package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

class OutboxRelayHealthIndicatorTest {

    @Test
    void isUpWhenTheRelayIsDisabled() {
        Health health = new OutboxRelayHealthIndicator(null).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("relay", "disabled");
    }

    @Test
    void isUpWhileTheRelayRuns() {
        OutboxRelayScheduler scheduler = mock(OutboxRelayScheduler.class);
        when(scheduler.fatalError()).thenReturn(Optional.empty());

        assertThat(new OutboxRelayHealthIndicator(scheduler).health().getStatus())
                .isEqualTo(Status.UP);
    }

    @Test
    void isDownAfterAFatalError() {
        OutboxRelayScheduler scheduler = mock(OutboxRelayScheduler.class);
        when(scheduler.fatalError()).thenReturn(Optional.of(new StackOverflowError()));

        Health health = new OutboxRelayHealthIndicator(scheduler).health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("error", "java.lang.StackOverflowError");
    }
}
