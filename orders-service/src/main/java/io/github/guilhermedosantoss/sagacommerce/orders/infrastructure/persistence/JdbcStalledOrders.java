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
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link StalledOrders} with plain JDBC: {@code stalled_since} is not written by the order aggregate (the JPA column
 * is not updatable), only by this reconciliation.
 *
 * <p>Locking (review finding M2). The candidates are read <em>without</em> locks, one index-ordered query per status
 * ({@code ix_orders_status_updated}). Each one is then locked by id with {@code SKIP LOCKED}, re-checked and marked in
 * its own short transaction. A single {@code status IN (...) ORDER BY updated_at ... FOR UPDATE} could not use the
 * index for the order: MySQL 8.4 sorted, and locked every qualifying row, not just the batch, for the whole run
 * (measured: 100 rows returned, 2,881 locked), so consumers applying events to those orders waited on it. Now a
 * consumer never waits for more than one single-row update, and a row a consumer holds is simply skipped.
 *
 * <p>An order is stalled while {@code stalled_since >= updated_at}: once it moves on (a transition writes a newer
 * {@code updated_at}) the old mark stops counting, and if it stalls again it is marked and reported again.
 */
@Repository
class JdbcStalledOrders implements StalledOrders {

    private static final String STILL_STALLED =
            " AND updated_at < ? AND (stalled_since IS NULL OR stalled_since < updated_at)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate oneRow;

    JdbcStalledOrders(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.oneRow = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<StalledOrder> markStalled(Instant updatedBefore, Instant now, int limit) {
        List<StalledOrder> candidates = new ArrayList<>();
        for (OrderStatus status : List.of(OrderStatus.PENDING, OrderStatus.CANCELLATION_PENDING)) {
            candidates.addAll(jdbc.query(
                    "SELECT id, status, payment_id, updated_at FROM orders WHERE status = ?" + STILL_STALLED
                            + " ORDER BY updated_at LIMIT ?",
                    JdbcStalledOrders::map,
                    status.name(),
                    utc(updatedBefore),
                    limit));
        }
        candidates.sort(Comparator.comparing(StalledOrder::updatedAt));
        List<StalledOrder> marked = new ArrayList<>(Math.min(limit, candidates.size()));
        for (StalledOrder candidate : candidates.subList(0, Math.min(limit, candidates.size()))) {
            StalledOrder order = oneRow.execute(tx -> mark(candidate.orderId(), updatedBefore, now));
            if (order != null) {
                marked.add(order);
            }
        }
        return marked;
    }

    /** Locks one order (skipped if a consumer holds it), re-checks it on committed state and marks it; or null. */
    private StalledOrder mark(OrderId orderId, Instant updatedBefore, Instant now) {
        List<StalledOrder> locked = jdbc.query(
                "SELECT id, status, payment_id, updated_at FROM orders WHERE id = ?"
                        + " AND status IN ('PENDING', 'CANCELLATION_PENDING')" + STILL_STALLED
                        + " FOR UPDATE SKIP LOCKED",
                JdbcStalledOrders::map,
                bytes(orderId.value()),
                utc(updatedBefore));
        if (locked.isEmpty()) {
            return null; // moved on, already marked, or a consumer is applying an event to it right now
        }
        jdbc.update("UPDATE orders SET stalled_since = ? WHERE id = ?", utc(now), bytes(orderId.value()));
        return locked.getFirst();
    }

    private static StalledOrder map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new StalledOrder(
                new OrderId(uuid(rs.getBytes("id"))),
                OrderStatus.valueOf(rs.getString("status")),
                rs.getBytes("payment_id") != null,
                rs.getObject("updated_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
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
