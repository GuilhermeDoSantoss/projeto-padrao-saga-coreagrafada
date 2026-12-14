package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyRecord;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.RequestFingerprint;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyAlreadyClaimedException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyStore;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * {@link IdempotencyKeyStore} on plain JDBC. The key is an insert-only row whose primary-key
 * violation <em>is</em> the concurrency signal, so a direct {@link DuplicateKeyException} is clearer
 * than an entity flush. It joins the JPA transaction through the shared DataSource connection.
 */
@Repository
class JdbcIdempotencyKeyStore implements IdempotencyKeyStore {

    private final JdbcTemplate jdbc;

    JdbcIdempotencyKeyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<IdempotencyRecord> find(IdempotencyKey key, Instant now) {
        return jdbc
                .query(
                        """
                        SELECT request_fingerprint, order_id, created_at, expires_at
                          FROM order_idempotency_keys
                         WHERE idempotency_key = ? AND expires_at >= ?
                        """,
                        (rs, rowNum) -> new IdempotencyRecord(
                                key,
                                new RequestFingerprint(rs.getString("request_fingerprint")),
                                new OrderId(uuid(rs.getBytes("order_id"))),
                                instant(rs.getObject("created_at", LocalDateTime.class)),
                                instant(rs.getObject("expires_at", LocalDateTime.class))),
                        key.value(),
                        utc(now))
                .stream()
                .findFirst();
    }

    @Override
    public void claim(IdempotencyRecord record) {
        // an expired key may be reused (blueprint 13): drop it before claiming
        jdbc.update(
                "DELETE FROM order_idempotency_keys WHERE idempotency_key = ? AND expires_at < ?",
                record.key().value(),
                utc(record.createdAt()));
        try {
            jdbc.update(
                    """
                            INSERT INTO order_idempotency_keys
                                (idempotency_key, request_fingerprint, order_id, created_at, expires_at)
                            VALUES (?, ?, ?, ?, ?)
                            """,
                    record.key().value(),
                    record.fingerprint().value(),
                    bytes(record.orderId().value()),
                    utc(record.createdAt()),
                    utc(record.expiresAt()));
        } catch (DuplicateKeyException ex) {
            throw new IdempotencyKeyAlreadyClaimedException(record.key(), ex);
        }
    }

    @Override
    public int purgeExpired(Instant now, int limit) {
        return jdbc.update(
                "DELETE FROM order_idempotency_keys WHERE expires_at < ? ORDER BY expires_at LIMIT ?", utc(now), limit);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    private static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    private static UUID uuid(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
