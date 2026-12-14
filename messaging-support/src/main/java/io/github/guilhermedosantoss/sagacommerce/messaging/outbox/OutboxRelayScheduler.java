package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Runs the {@link OutboxRelay} on a dedicated thread with a fixed delay between cycles.
 *
 * <ul>
 *   <li>A full batch that made progress is followed immediately by another one, so a backlog drains without
 *       waiting; a full batch that only rescheduled its rows (broker down) waits for the next poll.
 *   <li>An operational failure ({@link RuntimeException}, e.g. the database being unavailable) is logged and the
 *       next cycle retries; nothing is lost because the rows stay in the outbox.
 *   <li>A JVM {@link Error} (out of memory, stack overflow, linkage) is fatal: it is logged with its stack trace,
 *       recorded for the {@code outboxRelay} health indicator (which reports DOWN, so a liveness probe can restart
 *       the process) and rethrown, which ends the periodic task. The relay never keeps running in an unknown
 *       state after such an error.
 * </ul>
 */
public final class OutboxRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxRelay relay;
    private final Duration pollInterval;
    private final int batchSize;
    private final Duration shutdownTimeout;
    private ScheduledExecutorService executor;
    private volatile boolean running;
    private volatile Error fatalError;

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

    private void drain() {
        try {
            OutboxRelay.CycleResult result;
            do {
                result = relay.runOnce();
            } while (running && result.claimed() >= batchSize && madeProgress(result));
        } catch (RuntimeException ex) {
            log.warn("Outbox relay cycle failed; retrying on the next cycle: {}", ex.toString());
        } catch (Error fatal) {
            fatalError = fatal;
            log.error(
                    "Outbox relay stopped by a fatal error; no event will be published until the service restarts",
                    fatal);
            throw fatal;
        }
    }

    /** Rows that left PENDING (sent or parked) free the next claim; rescheduled or fenced rows do not. */
    private static boolean madeProgress(OutboxRelay.CycleResult result) {
        return result.sent() + result.parked() > 0;
    }

    /** The error that stopped the relay, if any. */
    public Optional<Error> fatalError() {
        return Optional.ofNullable(fatalError);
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
