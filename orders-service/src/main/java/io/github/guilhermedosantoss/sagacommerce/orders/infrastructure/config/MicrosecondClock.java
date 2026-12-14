package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Clock truncated to microseconds, the precision of MySQL {@code DATETIME(6)}. ({@code Clock.tick}
 * cannot be used: with a sub-millisecond tick its {@code millis()} divides by zero.)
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
