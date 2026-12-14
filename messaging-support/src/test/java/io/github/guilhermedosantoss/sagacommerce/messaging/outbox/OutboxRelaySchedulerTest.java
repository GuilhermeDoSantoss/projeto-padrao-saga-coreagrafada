package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.CycleResult;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OutboxRelaySchedulerTest {

    private static final int BATCH = 10;
    private final OutboxRelay relay = mock(OutboxRelay.class);
    private OutboxRelayScheduler scheduler;

    @AfterEach
    void stop() {
        if (scheduler != null) {
            scheduler.stop();
        }
    }

    @Test
    void anErrorInOneCycleDoesNotStopTheRelay() {
        when(relay.runOnce()).thenThrow(new NoClassDefFoundError("boom")).thenReturn(new CycleResult(0, 0, 0, 0, 0));
        scheduler = start(Duration.ofMillis(50));

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> verify(relay, atLeast(3)).runOnce());
    }

    @Test
    void aFullBatchThatPublishedNothingWaitsForTheNextPollInsteadOfSpinning() throws Exception {
        // the broker is down: every claimed row is rescheduled, none is sent
        when(relay.runOnce()).thenReturn(new CycleResult(BATCH, 0, BATCH, 0, 0));
        scheduler = start(Duration.ofMillis(200));

        Thread.sleep(700);

        verify(relay, atMost(5)).runOnce();
    }

    @Test
    void aFullSuccessfulBatchIsDrainedWithoutWaiting() {
        when(relay.runOnce())
                .thenReturn(new CycleResult(BATCH, BATCH, 0, 0, 0))
                .thenReturn(new CycleResult(BATCH, BATCH, 0, 0, 0))
                .thenReturn(new CycleResult(3, 3, 0, 0, 0))
                .thenReturn(new CycleResult(0, 0, 0, 0, 0));
        scheduler = start(Duration.ofSeconds(2));

        assertThat(scheduler.isRunning()).isTrue();
        // one scheduled run drains all three full/partial batches; without draining it would take 3 polls (6 s)
        await().atMost(Duration.ofMillis(3_500))
                .untilAsserted(() -> verify(relay, atLeast(3)).runOnce());
    }

    private OutboxRelayScheduler start(Duration pollInterval) {
        OutboxRelayScheduler started = new OutboxRelayScheduler(
                relay,
                new OutboxProperties.Relay(
                        true,
                        pollInterval,
                        BATCH,
                        Duration.ofSeconds(60),
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(60),
                        0.2,
                        10,
                        null));
        started.start();
        return started;
    }
}
