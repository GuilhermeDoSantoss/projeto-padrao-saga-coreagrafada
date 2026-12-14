package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.AdjustmentRecord;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.RequestFingerprint;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.AdjustmentKeyAlreadyClaimedException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockAdjustmentStore;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStockAdjustmentStore implements StockAdjustmentStore {

    private final JdbcClient jdbc;

    JdbcStockAdjustmentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<AdjustmentRecord> findByKey(IdempotencyKey key) {
        return jdbc.sql("""
                        SELECT id, request_fingerprint, product_id, delta, reason, available_after, reserved_after,
                               sold_after, created_at
                          FROM stock_adjustments WHERE idempotency_key = ?
                        """)
                .param(key.value())
                .query((rs, row) -> new AdjustmentRecord(
                        Sql.uuid(rs, "id"),
                        key,
                        new RequestFingerprint(rs.getString("request_fingerprint")),
                        Sql.uuid(rs, "product_id"),
                        rs.getInt("delta"),
                        rs.getString("reason"),
                        rs.getInt("available_after"),
                        rs.getInt("reserved_after"),
                        rs.getInt("sold_after"),
                        Sql.instant(rs, "created_at")))
                .optional();
    }

    @Override
    public void add(AdjustmentRecord record) {
        try {
            jdbc.sql("""
                            INSERT INTO stock_adjustments (id, product_id, delta, reason, idempotency_key,
                                request_fingerprint, available_after, reserved_after, sold_after, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """)
                    .params(
                            record.adjustmentId(),
                            record.productId(),
                            record.delta(),
                            record.reason(),
                            record.key().value(),
                            record.fingerprint().value(),
                            record.availableAfter(),
                            record.reservedAfter(),
                            record.soldAfter(),
                            Sql.utc(record.createdAt()))
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new AdjustmentKeyAlreadyClaimedException(record.key(), ex);
        }
    }
}
