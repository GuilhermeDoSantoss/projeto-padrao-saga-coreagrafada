package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Orders Service settings ({@code saga.orders.*}).
 *
 * @param idempotency retention and purge of {@code Idempotency-Key} records (blueprint §13)
 * @param inbox retention and purge of the transactional inbox (ADR-006)
 * @param reconciliation local reconciliation of stalled orders (ADR-014 §5)
 */
@ConfigurationProperties("saga.orders")
public record OrdersProperties(
        @DefaultValue Idempotency idempotency,
        @DefaultValue Inbox inbox,
        @DefaultValue Reconciliation reconciliation) {

    /**
     * @param stalledAfter a non-terminal order not updated for this long is marked {@code stalled_since}
     * @param interval delay between runs
     * @param batchSize orders marked per run
     */
    public record Reconciliation(
            @DefaultValue("2m") Duration stalledAfter,
            @DefaultValue("1m") Duration interval,
            @DefaultValue("100") int batchSize) {}

    /**
     * @param retention how long a processed event stays deduplicated; longer than the DLT retention plus a replay
     *     margin (ADR-006)
     * @param purgeInterval delay between purge runs
     * @param purgeBatchSize rows deleted per statement
     */
    public record Inbox(
            @DefaultValue("30d") Duration retention,
            @DefaultValue("1h") Duration purgeInterval,
            @DefaultValue("500") int purgeBatchSize) {

        public Inbox {
            if (retention.compareTo(Duration.ofDays(14)) <= 0) {
                throw new IllegalArgumentException("saga.orders.inbox.retention must exceed the 14-day DLT retention");
            }
            if (purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.orders.inbox.purge-batch-size must be >= 1");
            }
        }
    }

    /**
     * @param retention how long a key protects against duplicates; a repeat after this creates a new order
     * @param purgeInterval delay between purge runs
     * @param purgeBatchSize rows deleted per statement (keeps each delete transaction short)
     */
    public record Idempotency(
            @DefaultValue("7d") Duration retention,
            @DefaultValue("1h") Duration purgeInterval,
            @DefaultValue("500") int purgeBatchSize) {

        public Idempotency {
            if (retention.isNegative() || retention.isZero()) {
                throw new IllegalArgumentException("saga.orders.idempotency.retention must be positive");
            }
            if (purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.orders.idempotency.purge-batch-size must be >= 1");
            }
        }
    }
}
