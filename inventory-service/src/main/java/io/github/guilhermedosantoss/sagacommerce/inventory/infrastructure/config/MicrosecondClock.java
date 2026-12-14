package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Clock truncated to microseconds, the precision of PostgreSQL {@code timestamptz}, so an instant returned
 * to a client equals the stored one (an idempotent replay is identical to the first response).
 */
final class MicrosecondClock extends Clock {

    private final Clock delegate;

    MicrosecondClock(Clock delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public Instant instant() {
        return delegate.instant().truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    public long millis() {
        return delegate.millis();
    }

    @Override
    public ZoneId getZone() {
        return delegate.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MicrosecondClock(delegate.withZone(zone));
    }
}
