package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyStore;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes expired {@code Idempotency-Key} records in small batches, each in its own auto-committed
 * statement, so the purge never holds long locks. Failures are logged and retried on the next run.
 */
@Component
public class IdempotencyKeyPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyPurgeJob.class);

    private final IdempotencyKeyStore keys;
    private final Clock clock;
    private final int batchSize;

    IdempotencyKeyPurgeJob(IdempotencyKeyStore keys, Clock clock, OrdersProperties properties) {
        this.keys = keys;
        this.clock = clock;
        this.batchSize = properties.idempotency().purgeBatchSize();
    }

    @Scheduled(
            initialDelayString = "${saga.orders.idempotency.purge-interval:1h}",
            fixedDelayString = "${saga.orders.idempotency.purge-interval:1h}")
    void purge() {
        try {
            int total = purgeNow();
            if (total > 0) {
                log.info("Purged {} expired idempotency keys", total);
            }
        } catch (RuntimeException ex) {
            log.warn("Idempotency key purge failed; will retry on the next run: {}", ex.toString());
        }
    }

    /** Runs the purge synchronously and returns the number of deleted keys. */
    public int purgeNow() {
        int total = 0;
        int deleted;
        do {
            deleted = keys.purgeExpired(clock.instant(), batchSize);
            total += deleted;
        } while (deleted == batchSize);
        return total;
    }
}
