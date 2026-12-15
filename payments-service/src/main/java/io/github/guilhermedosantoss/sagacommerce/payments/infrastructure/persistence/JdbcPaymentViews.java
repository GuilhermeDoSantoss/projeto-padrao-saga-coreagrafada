package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence;

import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.bytes;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.instant;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.uuid;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentViews;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentView;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPaymentViews implements PaymentViews {

    private final JdbcClient jdbc;

    JdbcPaymentViews(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaymentView> findByOrderId(OrderId orderId) {
        return jdbc.sql("""
                        SELECT id, order_id, reservation_id, amount_cents, currency, payment_type, status, denial_reason,
                               attempt_count, requires_manual_review, last_error, created_at, updated_at, finalized_at
                          FROM payments WHERE order_id = ?
                        """)
                .param(bytes(orderId.value()))
                .query((rs, row) -> new PaymentView(
                        uuid(rs, "id"),
                        uuid(rs, "order_id"),
                        uuid(rs, "reservation_id"),
                        rs.getLong("amount_cents"),
                        rs.getString("currency"),
                        rs.getString("payment_type"),
                        rs.getString("status"),
                        rs.getString("denial_reason"),
                        rs.getInt("attempt_count"),
                        rs.getBoolean("requires_manual_review"),
                        rs.getString("last_error"),
                        instant(rs, "created_at"),
                        instant(rs, "updated_at"),
                        instant(rs, "finalized_at"),
                        List.of()))
                .optional()
                .map(view -> withAttempts(view));
    }

    private PaymentView withAttempts(PaymentView view) {
        List<PaymentView.Attempt> attempts = jdbc.sql("""
                        SELECT attempt_number, operation, result, error_detail, started_at, finished_at
                          FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number
                        """)
                .param(bytes(view.paymentId()))
                .query((rs, row) -> new PaymentView.Attempt(
                        rs.getInt("attempt_number"),
                        rs.getString("operation"),
                        rs.getString("result"),
                        rs.getString("error_detail"),
                        instant(rs, "started_at"),
                        instant(rs, "finished_at")))
                .list();
        return new PaymentView(
                view.paymentId(),
                view.orderId(),
                view.reservationId(),
                view.amountCents(),
                view.currency(),
                view.paymentType(),
                view.status(),
                view.denialReason(),
                view.attemptCount(),
                view.requiresManualReview(),
                view.lastError(),
                view.createdAt(),
                view.updatedAt(),
                view.finalizedAt(),
                attempts);
    }
}
