package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Inventory Service settings ({@code saga.inventory.*}).
 *
 * @param inbox retention and purge of {@code processed_messages} (blueprint §12.2)
 */
@ConfigurationProperties("saga.inventory")
public record InventoryProperties(
        @DefaultValue Inbox inbox, @DefaultValue Reconciliation reconciliation) {

    /**
     * @param agedAfter a reservation still {@code RESERVED} after this long is reported (never released, D14)
     * @param interval delay between runs
     * @param sampleSize oldest aged reservations listed in the log
     */
    public record Reconciliation(
            @DefaultValue("10m") Duration agedAfter,
            @DefaultValue("1m") Duration interval,
            @DefaultValue("20") int sampleSize) {}

    /**
     * @param retention how long a processed event is remembered; must exceed the DLT retention (14 days) plus
     *     a replay margin, so a replayed dead letter is still recognized as a duplicate
     * @param purgeInterval delay between purge runs
     * @param purgeBatchSize rows deleted per statement (keeps each delete transaction short)
     */
    public record Inbox(
            @DefaultValue("30d") Duration retention,
            @DefaultValue("1h") Duration purgeInterval,
            @DefaultValue("500") int purgeBatchSize) {

        public Inbox {
            if (retention.compareTo(Duration.ofDays(14)) <= 0) {
                throw new IllegalArgumentException(
                        "saga.inventory.inbox.retention must exceed the 14-day DLT retention");
            }
            if (purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.inventory.inbox.purge-batch-size must be >= 1");
            }
        }
    }
}
