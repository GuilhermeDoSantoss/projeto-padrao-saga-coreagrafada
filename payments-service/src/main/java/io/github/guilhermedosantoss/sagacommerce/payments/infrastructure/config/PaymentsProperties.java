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
 * @param reconciliation local reconciliation and provider consistency check (ADR-014 §5)
 */
@ConfigurationProperties("saga.payments")
public record PaymentsProperties(
        @DefaultValue Worker worker,
        @DefaultValue Unknown unknown,
        @DefaultValue Inbox inbox,
        @DefaultValue Reconciliation reconciliation) {

    /**
     * @param interval delay between runs
     * @param overdueAfter a PENDING or UNKNOWN payment due for longer than this means the worker is not keeping up
     * @param checkWindow finalized payments checked against the provider (by status query) on each run
     * @param checkLimit payments checked per run; with the interval, the highest rate the check can follow
     * @param checkBudget a run stops asking the provider after this long, so a provider that only times out does not
     *     hold the scheduler; the next run continues
     * @param settleLag payments finalized more recently than this are checked on a later run (their transaction may
     *     not have committed yet)
     */
    public record Reconciliation(
            @DefaultValue("1m") Duration interval,
            @DefaultValue("1m") Duration overdueAfter,
            @DefaultValue("1h") Duration checkWindow,
            @DefaultValue("2000") int checkLimit,
            @DefaultValue("1m") Duration settleLag,
            @DefaultValue("30s") Duration checkBudget) {}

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
            if (retention.compareTo(Duration.ofDays(14)) <= 0) {
                throw new IllegalArgumentException(
                        "saga.payments.inbox.retention must exceed the 14-day DLT retention");
            }
            if (purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.payments.inbox.purge-batch-size must be >= 1");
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
            @DefaultValue("30s") Duration lease,
            @DefaultValue("50") int maxBatchesPerPoll) {

        public Worker {
            if (batchSize < 1 || lease.isNegative() || lease.isZero() || maxBatchesPerPoll < 1) {
                throw new IllegalArgumentException(
                        "saga.payments.worker needs batch-size >= 1, a positive lease and max-batches-per-poll >= 1");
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
