package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Runs the {@link OutboxRelay} on a dedicated thread with a fixed delay between cycles. A cycle
 * that claims a full batch is followed immediately by another one, so a backlog drains without
 * waiting for the poll interval. Failures (for example, the database being unavailable) are logged
 * and the next cycle retries; nothing is lost because the rows stay in the outbox.
 */
public final class OutboxRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxRelay relay;
    private final Duration pollInterval;
    private final int batchSize;
    private final Duration shutdownTimeout;
    private ScheduledExecutorService executor;
    private volatile boolean running;

    public OutboxRelayScheduler(OutboxRelay relay, OutboxProperties.Relay settings) {
        this.relay = Objects.requireNonNull(relay, "relay");
        this.pollInterval = settings.pollInterval();
        this.batchSize = settings.batchSize();
        this.shutdownTimeout = settings.sendTimeout().plusSeconds(5);
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "saga-outbox-relay");
            thread.setDaemon(true);
            return thread;
        });
        running = true;
        executor.scheduleWithFixedDelay(
                this::drain, pollInterval.toMillis(), pollInterval.toMillis(), TimeUnit.MILLISECONDS);
        log.info("Outbox relay started (instance {}, poll {}, batch {})", relay.instanceId(), pollInterval, batchSize);
    }

    /**
     * Keeps draining while full batches make progress. A full batch that only rescheduled its rows (broker down)
     * waits for the next poll instead of spinning. Any Throwable is caught: an exception escaping a periodic task
     * would cancel it silently and stop publication for good while the service still looks healthy.
     */
    private void drain() {
        try {
            OutboxRelay.CycleResult result;
            do {
                result = relay.runOnce();
            } while (running && result.claimed() >= batchSize && result.sent() + result.parked() > 0);
        } catch (RuntimeException ex) {
            log.warn("Outbox relay cycle failed; retrying on the next cycle: {}", ex.toString());
        } catch (Throwable error) {
            log.error("Outbox relay cycle failed with an error; retrying on the next cycle", error);
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("Outbox relay stopped");
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
