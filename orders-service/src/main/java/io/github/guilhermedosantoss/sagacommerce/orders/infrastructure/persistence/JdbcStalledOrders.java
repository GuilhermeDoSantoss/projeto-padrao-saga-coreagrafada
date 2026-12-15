package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.StalledOrders;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.StalledOrder;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link StalledOrders} with plain JDBC: {@code stalled_since} is not written by the order aggregate (the JPA column
 * is not updatable), only by this reconciliation. The candidate rows are locked with {@code SKIP LOCKED}, so a
 * consumer applying an event to the same order is never blocked and the mark is decided on committed state.
 *
 * <p>An order is stalled while {@code stalled_since >= updated_at}: once it moves on (a transition writes a newer
 * {@code updated_at}) the old mark stops counting, and if it stalls again it is marked and reported again.
 */
@Repository
class JdbcStalledOrders implements StalledOrders {

    private final JdbcTemplate jdbc;

    JdbcStalledOrders(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public List<StalledOrder> markStalled(Instant updatedBefore, Instant now, int limit) {
        List<StalledOrder> candidates = jdbc.query(
                """
                SELECT id, status, payment_id, updated_at FROM orders
                 WHERE status IN ('PENDING', 'CANCELLATION_PENDING') AND updated_at < ?
                   AND (stalled_since IS NULL OR stalled_since < updated_at)
                 ORDER BY updated_at
                 LIMIT ?
                 FOR UPDATE SKIP LOCKED
                """,
                (rs, row) -> new StalledOrder(
                        new OrderId(uuid(rs.getBytes("id"))),
                        OrderStatus.valueOf(rs.getString("status")),
                        rs.getBytes("payment_id") != null,
                        rs.getObject("updated_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                utc(updatedBefore),
                limit);
        List<StalledOrder> marked = new ArrayList<>(candidates.size());
        for (StalledOrder order : candidates) {
            int updated = jdbc.update(
                    "UPDATE orders SET stalled_since = ? WHERE id = ?"
                            + " AND (stalled_since IS NULL OR stalled_since < updated_at)"
                            + " AND status IN ('PENDING', 'CANCELLATION_PENDING')",
                    utc(now),
                    bytes(order.orderId().value()));
            if (updated == 1) {
                marked.add(order);
            }
        }
        return marked;
    }

    @Override
    public Map<OrderStatus, Long> countStalled() {
        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        counts.put(OrderStatus.PENDING, 0L);
        counts.put(OrderStatus.CANCELLATION_PENDING, 0L);
        jdbc.query(
                "SELECT status, COUNT(*) AS n FROM orders WHERE stalled_since >= updated_at"
                        + " AND status IN ('PENDING', 'CANCELLATION_PENDING') GROUP BY status",
                rs -> {
                    counts.put(OrderStatus.valueOf(rs.getString("status")), rs.getLong("n"));
                });
        return counts;
    }

    /** DATETIME(6) columns hold UTC (blueprint §16): never the JVM's default time zone. */
    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static UUID uuid(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }
}
