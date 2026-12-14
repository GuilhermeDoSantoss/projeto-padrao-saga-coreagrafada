package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

/**
 * Column encodings that differ between the two supported databases.
 *
 * <ul>
 *   <li>UUID: {@code BINARY(16)} (big-endian) in MySQL, native {@code uuid} in PostgreSQL.
 *   <li>Timestamps: {@code DATETIME(6)} holding UTC wall time in MySQL (bound as UTC {@link
 *       LocalDateTime}, never converted by the driver), {@code timestamptz} in PostgreSQL.
 *   <li>Payload: MySQL {@code JSON} accepts a string; PostgreSQL {@code jsonb} needs a cast.
 * </ul>
 */
public enum OutboxSqlDialect {
    MYSQL("?"),
    POSTGRESQL("CAST(? AS jsonb)");

    private final String jsonPlaceholder;

    OutboxSqlDialect(String jsonPlaceholder) {
        this.jsonPlaceholder = jsonPlaceholder;
    }

    /** Detects the dialect from {@link java.sql.DatabaseMetaData#getDatabaseProductName()}. */
    public static OutboxSqlDialect fromProductName(String productName) {
        String name = productName.toLowerCase(Locale.ROOT);
        if (name.contains("mysql") || name.contains("mariadb")) {
            return MYSQL;
        }
        if (name.contains("postgresql")) {
            return POSTGRESQL;
        }
        throw new IllegalStateException("unsupported database for the outbox: " + productName);
    }

    String jsonPlaceholder() {
        return jsonPlaceholder;
    }

    /** JDBC bind value for a UUID column (also used by the inbox). */
    public Object bindUuid(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        if (this == POSTGRESQL) {
            return uuid;
        }
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    UUID readUuid(ResultSet resultSet, String column) throws SQLException {
        if (this == POSTGRESQL) {
            return resultSet.getObject(column, UUID.class);
        }
        byte[] bytes = resultSet.getBytes(column);
        if (bytes == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    /** JDBC bind value for a timestamp column (also used by the inbox). */
    public Object bindInstant(Instant instant) {
        if (instant == null) {
            return null;
        }
        return this == POSTGRESQL ? instant.atOffset(ZoneOffset.UTC) : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    Instant readInstant(ResultSet resultSet, String column) throws SQLException {
        if (this == POSTGRESQL) {
            OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
            return value == null ? null : value.toInstant();
        }
        LocalDateTime value = resultSet.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
