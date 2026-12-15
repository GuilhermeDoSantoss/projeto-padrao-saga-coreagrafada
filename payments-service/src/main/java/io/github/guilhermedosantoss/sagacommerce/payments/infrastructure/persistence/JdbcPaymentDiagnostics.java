package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence;

import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.bytes;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.instant;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.utc;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.uuid;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.FinalizedPayment;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentBacklog;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link PaymentDiagnostics} on MySQL; plain reads, no locks. */
@Repository
class JdbcPaymentDiagnostics implements PaymentDiagnostics {

    private final JdbcTemplate jdbc;

    JdbcPaymentDiagnostics(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public PaymentBacklog backlog(Instant now, Instant overdueBefore) {
        return jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(status = 'UNKNOWN'), 0) AS unknown,
                       COALESCE(SUM(status = 'UNKNOWN' AND requires_manual_review), 0) AS manual_review,
                       COALESCE(SUM(status IN ('PENDING', 'UNKNOWN') AND next_attempt_at < ?), 0) AS overdue,
                       COALESCE(SUM(status = 'PROCESSING' AND lease_until < ?), 0) AS expired_leases
                  FROM payments
                 WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN')
                """,
                (rs, row) -> new PaymentBacklog(
                        rs.getLong("unknown"),
                        rs.getLong("manual_review"),
                        rs.getLong("overdue"),
                        rs.getLong("expired_leases")),
                utc(overdueBefore),
                utc(now));
    }

    @Override
    public List<FinalizedPayment> finalizedAfter(
            Instant afterFinalizedAt, PaymentId afterPaymentId, Instant finalizedUntil, int limit) {
        // a null position id starts at afterFinalizedAt inclusive: no UUID sorts below sixteen zero bytes
        byte[] afterId = afterPaymentId == null ? new byte[16] : bytes(afterPaymentId.value());
        return jdbc.query(
                """
                SELECT id, status, provider_idempotency_key, finalized_at, amount_cents FROM payments
                 WHERE status IN ('AUTHORIZED', 'DENIED')
                   AND (finalized_at > ? OR (finalized_at = ? AND id > ?))
                   AND finalized_at <= ?
                 ORDER BY finalized_at, id
                 LIMIT ?
                """,
                (rs, row) -> new FinalizedPayment(
                        new PaymentId(uuid(rs, "id")),
                        PaymentStatus.valueOf(rs.getString("status")),
                        rs.getString("provider_idempotency_key"),
                        instant(rs, "finalized_at"),
                        rs.getLong("amount_cents")),
                utc(afterFinalizedAt),
                utc(afterFinalizedAt),
                afterId,
                utc(finalizedUntil),
                limit);
    }
}
