package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay.CycleResult;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class OutboxRelaySchedulerTest {

    private static final int BATCH = 10;
    private static final CycleResult EMPTY = new CycleResult(0, 0, 0, 0, 0);
    private final OutboxRelay relay = mock(OutboxRelay.class);
    private OutboxRelayScheduler scheduler;

    @AfterEach
    void stop() {
        if (scheduler != null) {
            scheduler.stop();
        }
    }

    @Test
    void anOperationalFailureIsRetriedOnTheNextCycle() {
        when(relay.runOnce())
                .thenThrow(new IllegalStateException("database unavailable"))
                .thenReturn(EMPTY);
        scheduler = start(Duration.ofMillis(50));

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> verify(relay, atLeast(3)).runOnce());
        assertThat(scheduler.fatalError()).isEmpty();
    }

    /** A JVM error is not swallowed: the relay stops, logs it and reports it, so the process can be restarted. */
    @Test
    void aFatalErrorStopsTheRelayAndIsReported(CapturedOutput output) throws Exception {
        OutOfMemoryError fatal = new OutOfMemoryError("simulated");
        when(relay.runOnce()).thenThrow(fatal).thenReturn(EMPTY);
        scheduler = start(Duration.ofMillis(50));

        await().atMost(Duration.ofSeconds(5)).until(() -> scheduler.fatalError().isPresent());
        Thread.sleep(500); // ten more poll intervals: no further cycle may run

        verify(relay, times(1)).runOnce();
        assertThat(scheduler.fatalError()).containsSame(fatal);
        assertThat(output).contains("Outbox relay stopped by a fatal error").contains("OutOfMemoryError");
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
                .thenReturn(EMPTY);
        scheduler = start(Duration.ofSeconds(2));

        // one scheduled run drains all three batches; without draining it would take 3 polls (6 s)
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
