package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Payments Service settings ({@code saga.payments.*}).
 *
 * @param worker payment worker (decision D12: polling, 1s)
 * @param unknown reconciliation of {@code UNKNOWN} payments (ADR-014)
 * @param inbox retention and purge of the transactional inbox (ADR-006)
 */
@ConfigurationProperties("saga.payments")
public record PaymentsProperties(
        @DefaultValue Worker worker,
        @DefaultValue Unknown unknown,
        @DefaultValue Inbox inbox) {

    /**
     * @param retention how long a processed event stays deduplicated; longer than the DLT retention plus a replay
     *     margin (ADR-006). The unique order id keeps protecting a purged event.
     * @param purgeInterval delay between purge runs
     * @param purgeBatchSize rows deleted per statement
     */
    public record Inbox(
            @DefaultValue("30d") Duration retention,
            @DefaultValue("1h") Duration purgeInterval,
            @DefaultValue("500") int purgeBatchSize) {

        public Inbox {
            if (retention.isNegative() || retention.isZero() || purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.payments.inbox needs a positive retention and batch size");
            }
        }
    }

    /**
     * @param enabled tests may turn the scheduled worker off and drive it themselves
     * @param pollInterval delay between cycles
     * @param batchSize payments claimed per cycle
     * @param lease how long a claim protects an attempt; after it expires another worker reconciles the payment
     */
    public record Worker(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("1s") Duration pollInterval,
            @DefaultValue("10") int batchSize,
            @DefaultValue("30s") Duration lease) {

        public Worker {
            if (batchSize < 1 || lease.isNegative() || lease.isZero()) {
                throw new IllegalArgumentException("saga.payments.worker needs batch-size >= 1 and a positive lease");
            }
        }
    }

    /**
     * @param initialDelay first reconciliation delay after an attempt without a decision
     * @param maxDelay cap of the exponential delay
     * @param manualReviewAfter age after which an UNKNOWN payment is flagged for a human (it keeps reconciling)
     */
    public record Unknown(
            @DefaultValue("5s") Duration initialDelay,
            @DefaultValue("5m") Duration maxDelay,
            @DefaultValue("30m") Duration manualReviewAfter) {}
}
