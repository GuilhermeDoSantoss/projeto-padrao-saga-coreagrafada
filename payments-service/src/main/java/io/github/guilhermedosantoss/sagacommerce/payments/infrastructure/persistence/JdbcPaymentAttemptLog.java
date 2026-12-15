package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence;

import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.bytes;
import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.utc;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAttemptLog;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPaymentAttemptLog implements PaymentAttemptLog {

    private final JdbcClient jdbc;

    JdbcPaymentAttemptLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void started(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Instant startedAt) {
        jdbc.sql("INSERT INTO payment_attempts (payment_id, attempt_number, operation, started_at) VALUES (?, ?, ?, ?)")
                .params(bytes(paymentId.value()), attemptNumber, operation.name(), utc(startedAt))
                .update();
    }

    @Override
    public void finished(PaymentId paymentId, int attemptNumber, String result, String detail, Instant finishedAt) {
        jdbc.sql("""
                        UPDATE payment_attempts SET result = ?, error_detail = ?, finished_at = ?
                         WHERE payment_id = ? AND attempt_number = ? AND result IS NULL
                        """)
                .params(
                        result,
                        detail == null || detail.length() <= 500 ? detail : detail.substring(0, 500),
                        utc(finishedAt),
                        bytes(paymentId.value()),
                        attemptNumber)
                .update();
    }
}
