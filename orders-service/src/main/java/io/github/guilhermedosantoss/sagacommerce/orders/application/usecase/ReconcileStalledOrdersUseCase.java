package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.StalledOrders;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Local reconciliation of Orders (ADR-014 §5): marks orders that stopped progressing with {@code stalled_since} so an
 * operator, a metric and the logs can see them. It <strong>never</strong> changes the status: a {@code PENDING}
 * order is not cancelled because time passed (the payment may be {@code UNKNOWN} and still be authorized), and a
 * {@code CANCELLATION_PENDING} order waits for the evidence of the release. Recovery happens through the events
 * (late delivery or dead-letter replay, ADR-017), not here.
 */
public final class ReconcileStalledOrdersUseCase {

    private final StalledOrders stalledOrders;
    private final Clock clock;
    private final Duration stalledAfter;
    private final int batchSize;

    public ReconcileStalledOrdersUseCase(
            StalledOrders stalledOrders, Clock clock, Duration stalledAfter, int batchSize) {
        this.stalledOrders = Objects.requireNonNull(stalledOrders, "stalledOrders");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.stalledAfter = Objects.requireNonNull(stalledAfter, "stalledAfter");
        if (stalledAfter.isNegative() || stalledAfter.isZero() || batchSize < 1) {
            throw new IllegalArgumentException("stalled-after must be positive and batch-size >= 1");
        }
        this.batchSize = batchSize;
    }

    /** Marks the orders that became stalled since the last run and returns them. */
    public List<StalledOrder> run() {
        Instant now = clock.instant();
        return stalledOrders.markStalled(now.minus(stalledAfter), now, batchSize);
    }
}
