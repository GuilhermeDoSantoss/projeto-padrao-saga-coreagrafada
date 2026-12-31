package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence;

import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.bytes;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.instant;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.utc;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.uuid;

import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAlreadyRequestedException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentRepository;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Payments on MySQL. The worker claim uses one locking read per status, each in index order with {@code FOR UPDATE SKIP
 * LOCKED}, so concurrent workers never claim the same payment and a claim locks at most {@code limit} rows of each
 * queue. A single query over several statuses would need a sort, and MySQL then locks every due row, not only the ones
 * it returns: a second worker would find nothing during a backlog.
 */
@Repository
class JdbcPaymentRepository implements PaymentRepository {

    private static final String COLUMNS = """
            id, order_id, reservation_id, customer_id, amount_cents, currency, payment_type, status, denial_reason,
            provider_idempotency_key, provider_reference, request_event_id, attempt_count, next_attempt_at,
            last_error, requires_manual_review, created_at, updated_at, finalized_at""";

    private final JdbcClient jdbc;
    private final MessageTracing tracing;

    JdbcPaymentRepository(JdbcClient jdbc, MessageTracing tracing) {
        this.jdbc = jdbc;
        this.tracing = tracing;
    }

    @Override
    public void add(Payment payment) {
        Payment.Snapshot s = payment.snapshot();
        try {
            // traceparent: context of the inventory.reserved consumer, continued later by the worker (ADR-010)
            jdbc.sql("INSERT INTO payments (" + COLUMNS
                            + ", traceparent) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .params(
                            bytes(s.id().value()),
                            bytes(s.orderId().value()),
                            bytes(s.reservationId().value()),
                            s.customerId().value(),
                            s.amount().amountCents(),
                            s.amount().currency().getCurrencyCode(),
                            s.paymentType().name(),
                            s.status().name(),
                            s.denialReason() == null ? null : s.denialReason().name(),
                            payment.providerIdempotencyKey(),
                            s.providerReference(),
                            bytes(s.requestEventId()),
                            s.attemptCount(),
                            utc(s.nextAttemptAt()),
                            s.lastError(),
                            s.requiresManualReview(),
                            utc(s.createdAt()),
                            utc(s.updatedAt()),
                            utc(s.finalizedAt()),
                            tracing.current().traceparent())
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new PaymentAlreadyRequestedException(s.orderId(), ex);
        }
    }

    @Override
    public Optional<Payment> findByOrderId(OrderId orderId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE order_id = ?")
                .param(bytes(orderId.value()))
                .query((rs, row) -> map(rs))
                .optional();
    }

    @Override
    public Optional<Payment> lockById(PaymentId id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = ? FOR UPDATE")
                .param(bytes(id.value()))
                .query((rs, row) -> map(rs))
                .optional();
    }

    /**
     * Abandoned attempts (lease expired, i.e. a crashed worker) come first: they are rare and the oldest work in
     * the system. Then {@code PENDING} and {@code UNKNOWN} share one queue ordered only by when they are due, so a
     * steady flow of new payments never starves the reconciliation of {@code UNKNOWN} ones.
     */
    @Override
    public List<Payment> lockClaimable(Instant now, int limit) {
        List<Payment> claimable = new ArrayList<>(jdbc.sql("SELECT " + COLUMNS + """
                         FROM payments
                        WHERE status = 'PROCESSING' AND lease_until < ?
                        ORDER BY lease_until
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """)
                .params(utc(now), limit)
                .query((rs, row) -> map(rs))
                .list());
        int remaining = limit - claimable.size();
        if (remaining > 0) {
            // merged by due time; the rows left out are unlocked when this short transaction ends
            Stream.concat(
                            lockDue(PaymentStatus.PENDING, now, remaining).stream(),
                            lockDue(PaymentStatus.UNKNOWN, now, remaining).stream())
                    .sorted(Comparator.comparing(p -> p.snapshot().nextAttemptAt()))
                    .limit(remaining)
                    .forEach(claimable::add);
        }
        return claimable;
    }

    private List<Payment> lockDue(PaymentStatus status, Instant now, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM payments
                        WHERE status = ? AND next_attempt_at <= ?
                        ORDER BY next_attempt_at
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """)
                .params(status.name(), utc(now), limit)
                .query((rs, row) -> map(rs))
                .list();
    }

    @Override
    public void saveClaim(Payment payment, String leaseOwner, Instant leaseUntil) {
        Payment.Snapshot s = payment.snapshot();
        int updated = jdbc.sql("""
                        UPDATE payments SET status = ?, attempt_count = ?, lease_owner = ?, lease_until = ?,
                               updated_at = ?
                         WHERE id = ? AND attempt_count = ? AND status IN ('PENDING', 'UNKNOWN', 'PROCESSING')
                        """)
                .params(
                        s.status().name(),
                        s.attemptCount(),
                        leaseOwner,
                        utc(leaseUntil),
                        utc(s.updatedAt()),
                        bytes(s.id().value()),
                        s.attemptCount() - 1)
                .update();
        requireOne(updated, s.id());
    }

    @Override
    public void saveResult(Payment payment) {
        Payment.Snapshot s = payment.snapshot();
        int updated = jdbc.sql("""
                        UPDATE payments SET status = ?, denial_reason = ?, provider_reference = ?, next_attempt_at = ?,
                               last_error = ?, requires_manual_review = ?, lease_owner = NULL, lease_until = NULL,
                               updated_at = ?, finalized_at = ?
                         WHERE id = ? AND attempt_count = ? AND status = 'PROCESSING'
                        """)
                .params(
                        s.status().name(),
                        s.denialReason() == null ? null : s.denialReason().name(),
                        s.providerReference(),
                        utc(s.nextAttemptAt()),
                        truncate(s.lastError()),
                        s.requiresManualReview(),
                        utc(s.updatedAt()),
                        utc(s.finalizedAt()),
                        bytes(s.id().value()),
                        s.attemptCount())
                .update();
        requireOne(updated, s.id());
    }

    private static void requireOne(int updated, PaymentId id) {
        if (updated != 1) {
            // defence in depth below the domain and the row lock: a final decision is never overwritten, and only
            // the attempt that holds the claim can store a result
            throw new IllegalStateException("payment " + id + " is not in the expected state for this attempt");
        }
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500);
    }

    private static Payment map(ResultSet rs) throws SQLException {
        String denial = rs.getString("denial_reason");
        return Payment.restore(new Payment.Snapshot(
                new PaymentId(uuid(rs, "id")),
                new OrderId(uuid(rs, "order_id")),
                new ReservationId(uuid(rs, "reservation_id")),
                new CustomerId(rs.getString("customer_id")),
                Money.brl(rs.getLong("amount_cents")),
                PaymentType.valueOf(rs.getString("payment_type")),
                uuid(rs, "request_event_id"),
                PaymentStatus.valueOf(rs.getString("status")),
                denial == null ? null : DenialReason.valueOf(denial),
                rs.getString("provider_reference"),
                rs.getInt("attempt_count"),
                instant(rs, "next_attempt_at"),
                rs.getString("last_error"),
                rs.getBoolean("requires_manual_review"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                instant(rs, "finalized_at")));
    }
}
