package io.github.guilhermedosantoss.sagacommerce.messaging.support;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/**
 * Generates time-ordered UUID version 7 identifiers (RFC 9562, section 5.7), monotonic within this
 * generator instance (ADR-003).
 *
 * <p>Layout: 48-bit Unix epoch milliseconds, 4-bit version, 12-bit counter ({@code rand_a}, used for
 * monotonicity inside the same millisecond), 2-bit variant and 62 random bits. When the 12-bit
 * counter overflows within one millisecond, the timestamp is advanced by one millisecond, which
 * keeps ordering strictly increasing.
 */
public final class UuidV7Generator {

    private static final int COUNTER_BITS = 12;
    private static final int MAX_COUNTER = (1 << COUNTER_BITS) - 1;

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private long lastMillis = -1;
    private int counter;

    public UuidV7Generator() {
        this(Clock.systemUTC());
    }

    public UuidV7Generator(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Returns a new UUIDv7 strictly greater than any previously returned by this instance. */
    public synchronized UUID next() {
        long millis = clock.millis();
        if (millis > lastMillis) {
            lastMillis = millis;
            counter = random.nextInt(MAX_COUNTER / 2); // random start leaves room to increment
        } else if (counter < MAX_COUNTER) {
            counter++;
        } else {
            lastMillis++;
            counter = 0;
        }
        long mostSignificant = (lastMillis & 0xFFFF_FFFF_FFFFL) << 16 | 0x7000L | counter;
        long leastSignificant = (random.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(mostSignificant, leastSignificant);
    }

    /** Extracts the Unix epoch milliseconds embedded in a UUIDv7. */
    public static long timestampMillis(UUID uuid) {
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("not a UUIDv7: " + uuid);
        }
        return uuid.getMostSignificantBits() >>> 16;
    }
}
