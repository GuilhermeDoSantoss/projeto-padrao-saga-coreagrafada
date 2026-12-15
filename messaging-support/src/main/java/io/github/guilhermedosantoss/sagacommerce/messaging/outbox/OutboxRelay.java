package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.PublishFailureClassifier.Kind;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.ExponentialBackoff;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.TracedOperation;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.W3cTraceContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polling publisher of the transactional outbox (ADR-005).
 *
 * <p>One cycle:
 *
 * <ol>
 *   <li><b>Claim</b> in a short transaction: rows that are {@code PENDING} and due, or {@code
 *       IN_FLIGHT} with an expired lease, using {@code FOR UPDATE SKIP LOCKED}. A row is only
 *       eligible when no older unsent row exists for the same aggregate, which preserves the
 *       per-aggregate order across concurrent relays. Claimed rows become {@code IN_FLIGHT} with a
 *       lease and {@code attempts + 1}.
 *   <li><b>Publish outside any transaction</b>: no database lock is held during network I/O.
 *   <li><b>Finalize with fencing</b>: each update is conditional on {@code lease_owner} and the
 *       claimed {@code attempts}; a relay whose lease expired cannot overwrite a newer claim. A row
 *       is marked {@code SENT} only after the broker acknowledgement.
 * </ol>
 *
 * <p>Delivery is at-least-once: a crash between the acknowledgement and {@code SENT} republishes
 * the same {@code eventId}, which consumers deduplicate (ADR-006).
 *
 * <p>Observability (ADR-010): each record is sent inside an {@code outbox publish} span, a child of the trace context
 * stored with the fact, so the Kafka producer span and the consumer that follows join the trace of the request that
 * produced the event. The stored {@code traceparent} is also copied to the record: with producer observation enabled
 * Spring Kafka replaces it by the producer span's context; without a tracer it still carries the original context.
 * {@link OutboxRelayMetrics} counts each finalization and the delay between the fact and its acknowledgement.
 */
public final class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final OutboxSqlDialect dialect;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;
    private final OutboxProperties.Relay settings;
    private final String instanceId;
    private final PublishFailureClassifier classifier;
    private final ExponentialBackoff backoff;
    private final MessageTracing tracing;
    private final OutboxRelayMetrics metrics;
    private final String claimExpiredLeasesSql;
    private final String claimDueEventsSql;

    public OutboxRelay(
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            OutboxSqlDialect dialect,
            KafkaTemplate<String, String> kafka,
            Clock clock,
            OutboxProperties.Relay settings,
            String instanceId,
            PublishFailureClassifier classifier) {
        this(
                jdbc,
                transactions,
                dialect,
                kafka,
                clock,
                settings,
                instanceId,
                classifier,
                MessageTracing.NOOP,
                OutboxRelayMetrics.NONE);
    }

    public OutboxRelay(
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            OutboxSqlDialect dialect,
            KafkaTemplate<String, String> kafka,
            Clock clock,
            OutboxProperties.Relay settings,
            String instanceId,
            PublishFailureClassifier classifier,
            MessageTracing tracing,
            OutboxRelayMetrics metrics) {
        this.tracing = Objects.requireNonNull(tracing, "tracing");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.kafka = Objects.requireNonNull(kafka, "kafka");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId");
        this.classifier = Objects.requireNonNull(classifier, "classifier");
        this.backoff = new ExponentialBackoff(settings.initialBackoff(), settings.maxBackoff());
        String columns = """
                SELECT o.id, o.topic, o.message_key, o.payload, o.event_type, o.schema_version,
                       o.traceparent, o.tracestate, o.attempts, o.unclassified_failures, o.created_at
                  FROM outbox_events o
                """;
        // An older unsent event of the same aggregate blocks this one: per-aggregate publication order.
        String headOfAggregate = """
                   AND NOT EXISTS (
                        SELECT 1 FROM outbox_events p
                         WHERE p.aggregate_id = o.aggregate_id
                           AND p.status <> 'SENT'
                           AND (p.created_at < o.created_at OR (p.created_at = o.created_at AND p.id < o.id)))
                """;
        // Two index-ordered queries instead of one OR + ORDER BY created_at: with a filesort, InnoDB locks every
        // eligible row before applying LIMIT, so a concurrent relay would find nothing to claim. Walking
        // ix_outbox_events_claim (status, next_attempt_at) lets LIMIT stop the scan and lock only the rows returned.
        this.claimExpiredLeasesSql = columns
                + " WHERE o.status = 'IN_FLIGHT' AND o.lease_until < ?\n"
                + headOfAggregate
                + " ORDER BY o.next_attempt_at, o.id LIMIT ? FOR UPDATE SKIP LOCKED";
        this.claimDueEventsSql = columns
                + " WHERE o.status = 'PENDING' AND o.next_attempt_at <= ?\n"
                + headOfAggregate
                + " ORDER BY o.next_attempt_at, o.id LIMIT ? FOR UPDATE SKIP LOCKED";
    }

    /** Runs one claim → publish → finalize cycle. */
    public CycleResult runOnce() {
        List<ClaimedEvent> claimed = claim();
        if (claimed.isEmpty()) {
            return CycleResult.EMPTY;
        }
        // The whole cycle, including a producer blocked on metadata (max.block.ms), must fit in sendTimeout,
        // which is shorter than the lease: otherwise another relay could reclaim rows still being sent.
        long deadline = System.nanoTime() + settings.sendTimeout().toNanos();
        List<TracedOperation> spans = claimed.stream().map(this::startSpan).toList();
        List<CompletableFuture<?>> sends = sendAll(claimed, spans, deadline);
        int sent = 0;
        int retried = 0;
        int parked = 0;
        int leaseLost = 0;
        int ended = 0;
        try {
            for (int i = 0; i < claimed.size(); i++) {
                ClaimedEvent event = claimed.get(i);
                Throwable failure = await(sends.get(i), deadline);
                Outcome outcome = failure == null ? markSent(event) : markFailed(event, failure);
                endSpan(spans.get(i), failure);
                ended++;
                metrics.finalized(event.topic(), outcome);
                if (outcome == Outcome.SENT) {
                    metrics.published(Duration.between(event.createdAt(), clock.instant()));
                }
                switch (outcome) {
                    case SENT -> sent++;
                    case RETRY_SCHEDULED -> retried++;
                    case PARKED -> parked++;
                    case LEASE_LOST -> leaseLost++;
                }
            }
        } finally {
            // a finalization that failed (database down) leaves its rows to the lease; their spans still end
            spans.subList(ended, spans.size()).forEach(TracedOperation::end);
        }
        CycleResult result = new CycleResult(claimed.size(), sent, retried, parked, leaseLost);
        log.debug("Outbox relay cycle by {}: {}", instanceId, result);
        return result;
    }

    List<ClaimedEvent> claim() {
        List<ClaimedEvent> claimed = transactions.execute(status -> {
            Instant now = clock.instant();
            List<ClaimedEvent> rows = new ArrayList<>(select(claimExpiredLeasesSql, now, settings.batchSize()));
            if (rows.size() < settings.batchSize()) {
                rows.addAll(select(claimDueEventsSql, now, settings.batchSize() - rows.size()));
            }
            if (!rows.isEmpty()) {
                Object leaseUntil = dialect.bindInstant(now.plus(settings.leaseDuration()));
                jdbc.batchUpdate(
                        """
                                UPDATE outbox_events
                                   SET status = 'IN_FLIGHT', lease_owner = ?, lease_until = ?, attempts = attempts + 1
                                 WHERE id = ?
                                """,
                        rows.stream()
                                .map(row -> new Object[] {instanceId, leaseUntil, dialect.bindUuid(row.id())})
                                .toList());
            }
            return rows;
        });
        return claimed == null ? List.of() : claimed;
    }

    /**
     * Sends the batch in order. Once a send fails synchronously for an environmental (retriable) reason, such as
     * no broker metadata, or the deadline passes, the remaining records are not sent: they fail with the same
     * cause and are rescheduled, instead of each blocking for max.block.ms.
     */
    private List<CompletableFuture<?>> sendAll(List<ClaimedEvent> claimed, List<TracedOperation> spans, long deadline) {
        List<CompletableFuture<?>> sends = new ArrayList<>(claimed.size());
        Throwable abort = null;
        for (int i = 0; i < claimed.size(); i++) {
            ClaimedEvent event = claimed.get(i);
            if (abort == null && System.nanoTime() >= deadline) {
                abort = new TimeoutException("send-timeout elapsed before the record could be sent");
            }
            if (abort != null) {
                sends.add(CompletableFuture.failedFuture(abort));
                continue;
            }
            CompletableFuture<?> future = spans.get(i).inScope(() -> send(event));
            if (future.isCompletedExceptionally()) {
                Throwable failure = future.exceptionNow();
                if (classifier.classify(failure) == Kind.RETRIABLE) {
                    abort = failure;
                }
            }
            sends.add(future);
        }
        return sends;
    }

    private CompletableFuture<?> send(ClaimedEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(event.topic(), event.messageKey(), event.payload());
        header(record, "event-id", event.id().toString());
        header(record, "event-type", event.eventType());
        header(record, "schema-version", Integer.toString(event.schemaVersion()));
        header(record, "traceparent", event.traceparent());
        header(record, "tracestate", event.tracestate());
        try {
            return kafka.send(record);
        } catch (RuntimeException ex) { // e.g. metadata wait exceeded max.block.ms
            return CompletableFuture.failedFuture(ex);
        }
    }

    /** Span of one publication, child of the context stored with the fact (a new trace when there is none). */
    private TracedOperation startSpan(ClaimedEvent event) {
        return tracing.start(
                "outbox publish",
                W3cTraceContext.of(event.traceparent(), event.tracestate()),
                Map.of(
                        "messaging.system", "kafka",
                        "messaging.destination.name", event.topic(),
                        "messaging.message.id", event.id().toString(),
                        "saga.event.type", event.eventType(),
                        "saga.order.id", event.messageKey(),
                        "outbox.attempt", Integer.toString(event.attempts()),
                        "outbox.relay", instanceId));
    }

    private static void endSpan(TracedOperation span, Throwable failure) {
        if (failure != null) {
            span.fail(failure);
        }
        span.end();
    }

    private static void header(ProducerRecord<String, String> record, String name, String value) {
        if (value != null) {
            record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private List<ClaimedEvent> select(String sql, Instant now, int limit) {
        return jdbc.query(
                sql,
                (rs, rowNum) -> new ClaimedEvent(
                        dialect.readUuid(rs, "id"),
                        rs.getString("topic"),
                        rs.getString("message_key"),
                        rs.getString("payload"),
                        rs.getString("event_type"),
                        rs.getInt("schema_version"),
                        rs.getString("traceparent"),
                        rs.getString("tracestate"),
                        rs.getInt("attempts") + 1,
                        rs.getInt("unclassified_failures"),
                        dialect.readInstant(rs, "created_at")),
                dialect.bindInstant(now),
                limit);
    }

    private static Throwable await(CompletableFuture<?> future, long deadlineNanos) {
        try {
            future.get(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
            return null;
        } catch (ExecutionException ex) {
            return ex.getCause() == null ? ex : ex.getCause();
        } catch (TimeoutException ex) {
            future.cancel(false);
            return ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ex;
        }
    }

    Outcome markSent(ClaimedEvent event) {
        int updated = jdbc.update(
                """
                        UPDATE outbox_events
                           SET status = 'SENT', published_at = ?, lease_owner = NULL, lease_until = NULL, last_error = NULL
                         WHERE id = ? AND status = 'IN_FLIGHT' AND lease_owner = ? AND attempts = ?
                        """, dialect.bindInstant(clock.instant()), dialect.bindUuid(event.id()), instanceId, event.attempts());
        if (updated == 0) {
            log.warn(
                    "Outbox event {} was published but its lease was lost; it may be published again (same eventId)",
                    event.id());
            return Outcome.LEASE_LOST;
        }
        return Outcome.SENT;
    }

    Outcome markFailed(ClaimedEvent event, Throwable failure) {
        Kind kind = classifier.classify(failure);
        // only unclassified failures count towards their limit: attempts also counts retriable failures and lease
        // reclaims, so after a long outage it would park an event on its first unclassified failure (review M1)
        int unclassified = event.unclassifiedFailures() + (kind == Kind.UNCLASSIFIED ? 1 : 0);
        boolean park = kind == Kind.NON_RETRIABLE
                || (kind == Kind.UNCLASSIFIED && unclassified >= settings.maxUnclassifiedAttempts());
        String error = describe(failure);
        int updated;
        if (park) {
            updated = jdbc.update("""
                            UPDATE outbox_events
                               SET status = 'PARKED', lease_owner = NULL, lease_until = NULL, last_error = ?,
                                   unclassified_failures = ?
                             WHERE id = ? AND status = 'IN_FLIGHT' AND lease_owner = ? AND attempts = ?
                            """, error, unclassified, dialect.bindUuid(event.id()), instanceId, event.attempts());
        } else {
            Instant nextAttempt = clock.instant().plus(retryDelay(event.attempts()));
            updated = jdbc.update(
                    """
                            UPDATE outbox_events
                               SET status = 'PENDING', next_attempt_at = ?, lease_owner = NULL, lease_until = NULL,
                                   last_error = ?, unclassified_failures = ?
                             WHERE id = ? AND status = 'IN_FLIGHT' AND lease_owner = ? AND attempts = ?
                            """,
                    dialect.bindInstant(nextAttempt),
                    error,
                    unclassified,
                    dialect.bindUuid(event.id()),
                    instanceId,
                    event.attempts());
        }
        if (updated == 0) {
            return Outcome.LEASE_LOST;
        }
        if (park) {
            log.error("Outbox event {} PARKED after attempt {} ({}): {}", event.id(), event.attempts(), kind, error);
            return Outcome.PARKED;
        }
        log.warn(
                "Outbox event {} publication failed on attempt {} ({}); will retry: {}",
                event.id(),
                event.attempts(),
                kind,
                error);
        return Outcome.RETRY_SCHEDULED;
    }

    Duration retryDelay(int attempts) {
        Duration base = backoff.delayAfter(attempts);
        long jitterMillis = (long) (base.toMillis()
                * settings.jitterRatio()
                * ThreadLocalRandom.current().nextDouble());
        Duration delay = base.plusMillis(jitterMillis);
        return delay.compareTo(settings.maxBackoff()) > 0 ? settings.maxBackoff() : delay; // blueprint §12.1 cap
    }

    private static String describe(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String text = root.getClass().getName() + ": " + Objects.toString(root.getMessage(), "");
        return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
    }

    String instanceId() {
        return instanceId;
    }

    /** A row claimed by this relay; {@code attempts} is the value written by the claim (fencing token). */
    record ClaimedEvent(
            UUID id,
            String topic,
            String messageKey,
            String payload,
            String eventType,
            int schemaVersion,
            String traceparent,
            String tracestate,
            int attempts,
            int unclassifiedFailures,
            Instant createdAt) {}

    /** Result of finalizing one claimed row. */
    enum Outcome {
        SENT,
        RETRY_SCHEDULED,
        PARKED,
        LEASE_LOST
    }

    /**
     * Summary of one cycle.
     *
     * @param claimed rows claimed
     * @param sent rows marked {@code SENT}
     * @param retried rows rescheduled
     * @param parked rows parked
     * @param leaseLost rows whose finalization was fenced off
     */
    public record CycleResult(int claimed, int sent, int retried, int parked, int leaseLost) {
        static final CycleResult EMPTY = new CycleResult(0, 0, 0, 0, 0);
    }
}
