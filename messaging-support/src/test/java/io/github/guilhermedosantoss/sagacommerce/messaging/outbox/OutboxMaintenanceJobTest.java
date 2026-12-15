package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The backlog gauges report what was measured, not a value that keeps changing between two measurements. */
class OutboxMaintenanceJobTest {

    private static final Instant T0 = Instant.parse("2026-12-15T12:00:00Z");

    private final MutableClock clock = new MutableClock(T0);
    private final OutboxMaintenance maintenance = mock(OutboxMaintenance.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /**
     * An event 2 s old when the backlog is measured is published right after: 25 s later, before the next refresh,
     * the gauge must still say 2 s. It used to compute the age at scrape time and said 27 s (benchmark: 29 s while the
     * measured publication delay was 0.5 s at p95), which also fed the outbox age alert.
     */
    @Test
    void theOldestAgeIsTheOneMeasuredWithTheSnapshot() {
        when(maintenance.backlog()).thenReturn(new OutboxBacklog(3, 1, 0, T0.minusSeconds(2)));
        OutboxMaintenanceJob job = job();

        job.refreshBacklog();
        clock.advance(Duration.ofSeconds(25));

        assertThat(age()).isEqualTo(2.0);
        assertThat(meters.get("saga.outbox.events")
                        .tag("status", "PENDING")
                        .gauge()
                        .value())
                .isEqualTo(3.0);
    }

    @Test
    void anEmptyBacklogHasNoAgeAndAFailedRefreshKeepsTheLastMeasurement() {
        when(maintenance.backlog())
                .thenReturn(OutboxBacklog.EMPTY)
                .thenReturn(new OutboxBacklog(1, 0, 0, T0.minusSeconds(130)))
                .thenThrow(new IllegalStateException("database down"));
        OutboxMaintenanceJob job = job();

        job.refreshBacklog();
        assertThat(age()).isZero();
        job.refreshBacklog();
        assertThat(age()).isEqualTo(130.0);
        clock.advance(Duration.ofSeconds(30));
        job.refreshBacklog();
        assertThat(age()).as("the last measurement, not an invented one").isEqualTo(130.0);
    }

    private double age() {
        return meters.get("saga.outbox.oldest.pending.age").gauge().value();
    }

    private OutboxMaintenanceJob job() {
        OutboxMaintenanceProperties properties = new OutboxMaintenanceProperties(
                true, Duration.ofDays(7), Duration.ofHours(1), 500, Duration.ofSeconds(30));
        return new OutboxMaintenanceJob(maintenance, properties, clock, meters);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
