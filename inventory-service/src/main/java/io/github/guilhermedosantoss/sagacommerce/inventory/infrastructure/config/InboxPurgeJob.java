package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.JdbcInbox;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes inbox records older than the retention in small batches, each in its own short statement.
 * Business constraints keep protecting a purged event (ADR-006). Failures are logged and retried next run.
 */
@Component
class InboxPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(InboxPurgeJob.class);

    private final JdbcInbox inbox;
    private final Clock clock;
    private final Duration retention;
    private final int batchSize;

    InboxPurgeJob(JdbcInbox inbox, Clock clock, InventoryProperties properties) {
        this.inbox = inbox;
        this.clock = clock;
        this.retention = properties.inbox().retention();
        this.batchSize = properties.inbox().purgeBatchSize();
    }

    @Scheduled(
            initialDelayString = "${saga.inventory.inbox.purge-interval:1h}",
            fixedDelayString = "${saga.inventory.inbox.purge-interval:1h}")
    void purge() {
        try {
            int total = purgeNow();
            if (total > 0) {
                log.info("Purged {} inbox records older than {}", total, retention);
            }
        } catch (RuntimeException ex) {
            log.warn("Inbox purge failed; will retry on the next run: {}", ex.toString());
        }
    }

    /** Runs the purge synchronously and returns the number of deleted records. */
    int purgeNow() {
        var cutoff = clock.instant().minus(retention);
        int total = 0;
        int deleted;
        do {
            deleted = inbox.purgeProcessedBefore(cutoff, batchSize);
            total += deleted;
        } while (deleted == batchSize);
        return total;
    }
}
