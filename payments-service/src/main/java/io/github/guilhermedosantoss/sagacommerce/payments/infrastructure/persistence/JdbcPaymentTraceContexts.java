package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence;

import static io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.MySqlCodec.bytes;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads the W3C {@code traceparent} stored with a payment (migration 0007, ADR-010). Observability only: it runs in its
 * own auto-commit statement, outside the worker's claim and result transactions, and a database error gives an empty
 * context (the attempt then starts a new trace) instead of failing the attempt.
 */
@Component
public final class JdbcPaymentTraceContexts {

    private static final Logger log = LoggerFactory.getLogger(JdbcPaymentTraceContexts.class);

    private final JdbcClient jdbc;

    JdbcPaymentTraceContexts(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public Optional<String> of(PaymentId id) {
        try {
            return jdbc.sql("SELECT traceparent FROM payments WHERE id = ?")
                    .param(bytes(id.value()))
                    .query(String.class)
                    .optional();
        } catch (DataAccessException ex) {
            log.debug("Trace context of payment {} unavailable; the attempt starts a new trace", id.value(), ex);
            return Optional.empty();
        }
    }
}
