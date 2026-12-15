package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Scheduled outbox housekeeping: purges old {@code SENT} rows and refreshes the backlog gauges
 * ({@code saga.outbox.events{status}}, {@code saga.outbox.oldest.pending.age}). Runs only when the service enables
 * scheduling. A failure is logged and retried on the next run; it never affects publication.
 */
public final class OutboxMaintenanceJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxMaintenanceJob.class);

    private final OutboxMaintenance maintenance;
    private final OutboxMaintenanceProperties properties;
    private final Clock clock;
    private final AtomicReference<OutboxBacklog> backlog = new AtomicReference<>(OutboxBacklog.EMPTY);
    // Measured when the snapshot is taken, the only moment it is true: computed at scrape time, the age of an event
    // published right after the snapshot kept growing until the next refresh (up to backlog-interval, 30 s; the
    // final review benchmark showed 29 s while the measured publication delay was 0.5 s at p95).
    private final AtomicReference<Duration> oldestPendingAge = new AtomicReference<>(Duration.ZERO);

    public OutboxMaintenanceJob(
            OutboxMaintenance maintenance, OutboxMaintenanceProperties properties, Clock clock, MeterRegistry meters) {
        this.maintenance = Objects.requireNonNull(maintenance, "maintenance");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (meters != null) {
            gauge(meters, "PENDING", () -> backlog.get().pending());
            gauge(meters, "IN_FLIGHT", () -> backlog.get().inFlight());
            gauge(meters, "PARKED", () -> backlog.get().parked());
            Gauge.builder(
                            "saga.outbox.oldest.pending.age",
                            () -> oldestPendingAge.get().toSeconds())
                    .baseUnit("seconds")
                    .description("Age of the oldest outbox event not yet acknowledged by the broker, when the backlog "
                            + "was last measured (every backlog-interval)")
                    .register(meters);
        }
    }

    @Scheduled(
            initialDelayString = "${saga.messaging.outbox.maintenance.purge-interval:1h}",
            fixedDelayString = "${saga.messaging.outbox.maintenance.purge-interval:1h}")
    void purge() {
        try {
            int purged = purgeNow();
            if (purged > 0) {
                log.info("Purged {} SENT outbox rows older than {}", purged, properties.sentRetention());
            }
        } catch (RuntimeException ex) {
            log.warn("Outbox purge failed; will retry on the next run: {}", ex.toString());
        }
    }

    @Scheduled(
            initialDelayString = "${saga.messaging.outbox.maintenance.backlog-interval:30s}",
            fixedDelayString = "${saga.messaging.outbox.maintenance.backlog-interval:30s}")
    void refreshBacklog() {
        try {
            OutboxBacklog current = maintenance.backlog();
            backlog.set(current);
            oldestPendingAge.set(current.oldestPendingAge(clock.instant()));
            if (current.parked() > 0) {
                log.warn(
                        "Outbox has {} PARKED event(s): they will never be published without an operator "
                                + "(runbook: docs/operations/dlt-runbook.md)",
                        current.parked());
            }
        } catch (RuntimeException ex) {
            log.warn("Outbox backlog refresh failed: {}", ex.toString());
        }
    }

    /** Runs the purge synchronously until no batch is full; returns the number of deleted rows. */
    public int purgeNow() {
        Instant cutoff = clock.instant().minus(properties.sentRetention());
        int total = 0;
        int deleted;
        do {
            deleted = maintenance.purgeSentBefore(cutoff, properties.purgeBatchSize());
            total += deleted;
        } while (deleted == properties.purgeBatchSize());
        return total;
    }

    /** The last snapshot; refreshed by the schedule. */
    public OutboxBacklog lastBacklog() {
        return backlog.get();
    }

    private static void gauge(MeterRegistry meters, String status, java.util.function.Supplier<Number> value) {
        Gauge.builder("saga.outbox.events", value)
                .tag("status", status)
                .description("Outbox events not yet acknowledged by the broker, by status")
                .register(meters);
    }
}
