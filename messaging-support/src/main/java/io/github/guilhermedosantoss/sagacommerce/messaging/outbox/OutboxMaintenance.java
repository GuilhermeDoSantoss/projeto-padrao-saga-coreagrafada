package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Housekeeping queries on {@code outbox_events}, on MySQL and PostgreSQL.
 *
 * <p>The purge deletes only {@code SENT} rows published before the cutoff, in bounded batches. A {@code PENDING},
 * {@code IN_FLIGHT} or {@code PARKED} row is never deleted: it is an event the broker has not acknowledged, and
 * removing it would lose it.
 */
public final class OutboxMaintenance {

    private final JdbcTemplate jdbc;
    private final OutboxSqlDialect dialect;
    private final String purgeSql;

    public OutboxMaintenance(JdbcTemplate jdbc, OutboxSqlDialect dialect) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.purgeSql = dialect == OutboxSqlDialect.POSTGRESQL
                // PostgreSQL has no DELETE ... LIMIT: bound the batch through the primary key
                ? """
                  DELETE FROM outbox_events WHERE id IN (
                      SELECT id FROM outbox_events
                       WHERE status = 'SENT' AND published_at < ? ORDER BY published_at LIMIT ?)
                  """
                : "DELETE FROM outbox_events WHERE status = 'SENT' AND published_at < ? ORDER BY published_at LIMIT ?";
    }

    /** Deletes up to {@code batchSize} {@code SENT} rows published before {@code cutoff}; returns how many. */
    public int purgeSentBefore(Instant cutoff, int batchSize) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be >= 1");
        }
        return jdbc.update(purgeSql, dialect.bindInstant(cutoff), batchSize);
    }

    public OutboxBacklog backlog() {
        return jdbc.queryForObject(
                """
                SELECT SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END)   AS pending,
                       SUM(CASE WHEN status = 'IN_FLIGHT' THEN 1 ELSE 0 END) AS in_flight,
                       SUM(CASE WHEN status = 'PARKED' THEN 1 ELSE 0 END)    AS parked,
                       MIN(CASE WHEN status IN ('PENDING', 'IN_FLIGHT') THEN created_at END) AS oldest_pending
                  FROM outbox_events
                 WHERE status <> 'SENT'
                """,
                (rs, row) -> new OutboxBacklog(
                        rs.getLong("pending"),
                        rs.getLong("in_flight"),
                        rs.getLong("parked"),
                        dialect.readInstant(rs, "oldest_pending")));
    }
}
