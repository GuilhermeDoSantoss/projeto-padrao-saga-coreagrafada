package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox housekeeping ({@code saga.messaging.outbox.maintenance.*}, PEND-F2-04).
 *
 * @param enabled whether the purge and the backlog refresh run on a schedule
 * @param sentRetention how long a {@code SENT} row is kept after its publication. It is not used for deduplication
 *     (consumers deduplicate by {@code eventId} in their inbox), only for diagnosis; {@code PENDING},
 *     {@code IN_FLIGHT} and {@code PARKED} rows are never purged
 * @param purgeInterval delay between purge runs
 * @param purgeBatchSize rows deleted per statement (short transactions)
 * @param backlogInterval delay between refreshes of the backlog gauges
 */
@ConfigurationProperties(prefix = "saga.messaging.outbox.maintenance")
public record OutboxMaintenanceProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("7d") Duration sentRetention,
        @DefaultValue("1h") Duration purgeInterval,
        @DefaultValue("500") int purgeBatchSize,
        @DefaultValue("30s") Duration backlogInterval) {

    public OutboxMaintenanceProperties {
        if (sentRetention.isNegative() || sentRetention.isZero()) {
            throw new IllegalArgumentException("saga.messaging.outbox.maintenance.sent-retention must be positive");
        }
        if (purgeBatchSize < 1) {
            throw new IllegalArgumentException("saga.messaging.outbox.maintenance.purge-batch-size must be >= 1");
        }
    }
}
