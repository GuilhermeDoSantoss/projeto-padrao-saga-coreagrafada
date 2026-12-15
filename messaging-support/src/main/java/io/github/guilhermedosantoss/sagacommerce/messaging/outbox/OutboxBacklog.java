package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Duration;
import java.time.Instant;

/**
 * Snapshot of the outbox, for diagnosis and alerting (not for readiness: the service keeps accepting commands while
 * the broker is down, ADR-005).
 *
 * @param oldestPending creation time of the oldest {@code PENDING} or {@code IN_FLIGHT} row, or {@code null}
 */
public record OutboxBacklog(long pending, long inFlight, long parked, Instant oldestPending) {

    public static final OutboxBacklog EMPTY = new OutboxBacklog(0, 0, 0, null);

    /** Age of the oldest event still waiting for the broker; zero when nothing waits. */
    public Duration oldestPendingAge(Instant now) {
        return oldestPending == null ? Duration.ZERO : Duration.between(oldestPending, now);
    }
}
