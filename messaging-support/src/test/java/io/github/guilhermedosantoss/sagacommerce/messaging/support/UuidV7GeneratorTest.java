package io.github.guilhermedosantoss.sagacommerce.messaging.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {

    @Test
    void producesVersion7WithRfc9562VariantAndEmbeddedTimestamp() {
        Instant now = Instant.parse("2026-12-14T10:15:30.123Z");
        UUID uuid = new UuidV7Generator(Clock.fixed(now, ZoneOffset.UTC)).next();

        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2);
        assertThat(UuidV7Generator.timestampMillis(uuid)).isEqualTo(now.toEpochMilli());
    }

    @Test
    void isStrictlyMonotonicEvenWhenTheClockDoesNotMove() {
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(Instant.now(), ZoneOffset.UTC));
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) { // more than the 4096 counter values of one millisecond
            ids.add(generator.next());
        }

        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i)).isGreaterThan(ids.get(i - 1));
            assertThat(unsignedCompare(ids.get(i), ids.get(i - 1))).isPositive();
        }
        assertThat(new HashSet<>(ids)).hasSize(ids.size());
    }

    @Test
    void rejectsTimestampExtractionFromOtherVersions() {
        assertThatIllegalArgumentException().isThrownBy(() -> UuidV7Generator.timestampMillis(UUID.randomUUID()));
    }

    /** Byte order used by BINARY(16) and PostgreSQL uuid comparisons. */
    private static int unsignedCompare(UUID a, UUID b) {
        int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    }
}
