package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Transactional inbox on {@code processed_messages} (ADR-006, blueprint §12.2), identical on MySQL and
 * PostgreSQL.
 *
 * <p>{@link #register} must be the <strong>first statement</strong> of the consumer transaction: the
 * primary key {@code (consumer_name, event_id)} is the deduplication barrier. A concurrent delivery of the
 * same event blocks on the key until the first transaction ends, then fails as a duplicate. The duplicate
 * surfaces as {@link DuplicateMessageException}, which rolls the transaction back (on PostgreSQL the
 * violation has already aborted it); nothing else needed to happen in it.
 */
public final class JdbcInbox {

    private static final String INSERT = """
            INSERT INTO processed_messages (consumer_name, event_id, event_type, order_id, outcome, processed_at)
            VALUES (?, ?, ?, ?, 'APPLIED', ?)
            """;
    private static final String UPDATE_OUTCOME =
            "UPDATE processed_messages SET outcome = ? WHERE consumer_name = ? AND event_id = ?";

    private final JdbcTemplate jdbc;
    private final OutboxSqlDialect dialect;
    private final Clock clock;
    private final String purgeSql;

    public JdbcInbox(JdbcTemplate jdbc, OutboxSqlDialect dialect, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.purgeSql = dialect == OutboxSqlDialect.POSTGRESQL
                // PostgreSQL has no DELETE ... LIMIT: bound the batch through the primary key
                ? """
                  DELETE FROM processed_messages WHERE (consumer_name, event_id) IN (
                      SELECT consumer_name, event_id FROM processed_messages
                       WHERE processed_at < ? ORDER BY processed_at LIMIT ?)
                  """
                : "DELETE FROM processed_messages WHERE processed_at < ? ORDER BY processed_at LIMIT ?";
    }

    /**
     * Records the delivery with outcome {@link InboxOutcome#APPLIED}.
     *
     * @param consumerName the Kafka consumer group ({@code <service>.<topic>}), never the listener id
     * @param orderId saga key of the event, kept for diagnosis
     * @throws DuplicateMessageException if this consumer already processed the event
     * @throws IllegalStateException if no transaction is active (the dedup would not be atomic with the effect)
     */
    public void register(String consumerName, UUID eventId, String eventType, UUID orderId) {
        Objects.requireNonNull(consumerName, "consumerName");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(orderId, "orderId");
        requireTransaction(eventId);
        try {
            jdbc.update(
                    INSERT,
                    consumerName,
                    dialect.bindUuid(eventId),
                    eventType,
                    dialect.bindUuid(orderId),
                    dialect.bindInstant(clock.instant()));
        } catch (DuplicateKeyException ex) {
            throw new DuplicateMessageException(consumerName, eventId, ex);
        }
    }

    /** Downgrades the outcome of a registered delivery, in the same transaction. */
    public void recordOutcome(String consumerName, UUID eventId, InboxOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        requireTransaction(eventId);
        int updated = jdbc.update(UPDATE_OUTCOME, outcome.name(), consumerName, dialect.bindUuid(eventId));
        if (updated != 1) {
            throw new IllegalStateException("event " + eventId + " is not registered for " + consumerName);
        }
    }

    /**
     * Deletes up to {@code batchSize} records processed before {@code cutoff}, oldest first, in one
     * statement (short transaction). Business constraints keep protecting a purged event (ADR-006).
     *
     * @return the number of deleted records
     */
    public int purgeProcessedBefore(Instant cutoff, int batchSize) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be >= 1");
        }
        return jdbc.update(purgeSql, dialect.bindInstant(cutoff), batchSize);
    }

    private static void requireTransaction(UUID eventId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "inbox access must run inside the consumer transaction (event " + eventId + ")");
        }
    }
}
