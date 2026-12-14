package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class MicrosecondClockTest {

    @Test
    void truncatesToMicrosecondsAndStillServesMillis() {
        Clock clock =
                new MicrosecondClock(Clock.fixed(Instant.parse("2026-12-14T10:00:00.123456789Z"), ZoneOffset.UTC));

        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-12-14T10:00:00.123456Z"));
        assertThat(clock.millis())
                .isEqualTo(Instant.parse("2026-12-14T10:00:00.123Z").toEpochMilli());
        assertThat(clock.withZone(ZoneOffset.ofHours(-3)).instant()).isEqualTo(clock.instant());
    }
}
