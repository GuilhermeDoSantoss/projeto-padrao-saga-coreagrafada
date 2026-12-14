package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Appends messages to {@code outbox_events} <strong>inside the caller's transaction</strong>, so the
 * business change and the event commit or roll back together (ADR-005).
 *
 * <p>Calling it without an active transaction is a programming error and fails fast: writing the
 * event in its own transaction would reintroduce the dual-write problem the outbox exists to solve.
 */
public final class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final OutboxSqlDialect dialect;
    private final Clock clock;
    private final String insertSql;

    public OutboxWriter(JdbcTemplate jdbc, OutboxSqlDialect dialect, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.insertSql = """
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, topic, message_key,
                    schema_version, payload, correlation_id, causation_id, traceparent, tracestate,
                    status, attempts, next_attempt_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, {payload}, ?, ?, ?, ?, 'PENDING', 0, ?, ?)
                """.replace("{payload}", dialect.jsonPlaceholder());
    }

    /**
     * Appends the message as {@code PENDING}, immediately eligible for publication.
     *
     * @throws IllegalStateException if no transaction is active
     */
    public void append(OutboxMessage message) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "outbox append must run inside the business transaction (event " + message.eventId() + ")");
        }
        Instant now = clock.instant();
        jdbc.update(
                insertSql,
                dialect.bindUuid(message.eventId()),
                message.aggregateType(),
                dialect.bindUuid(message.aggregateId()),
                message.eventType(),
                message.topic(),
                message.messageKey(),
                message.schemaVersion(),
                message.payload(),
                dialect.bindUuid(message.correlationId()),
                dialect.bindUuid(message.causationId()),
                message.traceparent(),
                message.tracestate(),
                dialect.bindInstant(now),
                dialect.bindInstant(now));
    }
}
