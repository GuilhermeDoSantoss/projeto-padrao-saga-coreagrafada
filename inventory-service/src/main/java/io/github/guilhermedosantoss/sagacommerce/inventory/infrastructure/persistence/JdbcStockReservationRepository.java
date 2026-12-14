package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ReservationAlreadyExistsException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationStatus;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Currency;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reservation decisions; {@code UNIQUE(order_id)} is the final barrier of INV-03. */
@Repository
class JdbcStockReservationRepository implements StockReservationRepository {

    private static final String COLUMNS = """
            id, order_id, product_id, quantity, unit_price_cents, total_amount_cents, currency, status,
            rejection_reason, created_at, updated_at, confirmed_at, released_at""";

    private final JdbcClient jdbc;

    JdbcStockReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(StockReservation reservation) {
        try {
            jdbc.sql("INSERT INTO stock_reservations (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .params(
                            reservation.id().value(),
                            reservation.orderId().value(),
                            reservation.productId().value(),
                            reservation.quantity(),
                            reservation.unitPrice() == null
                                    ? null
                                    : reservation.unitPrice().amountCents(),
                            reservation.totalAmount() == null
                                    ? null
                                    : reservation.totalAmount().amountCents(),
                            reservation.unitPrice() == null
                                    ? null
                                    : reservation.unitPrice().currency().getCurrencyCode(),
                            reservation.status().name(),
                            reservation.rejectionReason() == null
                                    ? null
                                    : reservation.rejectionReason().name(),
                            Sql.utc(reservation.createdAt()),
                            Sql.utc(reservation.updatedAt()),
                            Sql.utc(reservation.confirmedAt()),
                            Sql.utc(reservation.releasedAt()))
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new ReservationAlreadyExistsException(reservation.orderId(), ex);
        }
    }

    @Override
    public Optional<StockReservation> findByOrderId(OrderId orderId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM stock_reservations WHERE order_id = ?")
                .param(orderId.value())
                .query((rs, row) -> map(rs))
                .optional();
    }

    @Override
    public Optional<StockReservation> lockByOrderId(OrderId orderId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM stock_reservations WHERE order_id = ? FOR UPDATE")
                .param(orderId.value())
                .query((rs, row) -> map(rs))
                .optional();
    }

    @Override
    public void update(StockReservation reservation) {
        int updated = jdbc.sql("""
                        UPDATE stock_reservations
                           SET status = ?, updated_at = ?, confirmed_at = ?, released_at = ?
                         WHERE id = ?
                        """)
                .params(
                        reservation.status().name(),
                        Sql.utc(reservation.updatedAt()),
                        Sql.utc(reservation.confirmedAt()),
                        Sql.utc(reservation.releasedAt()),
                        reservation.id().value())
                .update();
        if (updated != 1) {
            throw new IllegalStateException("reservation " + reservation.id() + " not found");
        }
    }

    private static StockReservation map(ResultSet rs) throws SQLException {
        String currency = rs.getString("currency");
        Long unitPrice = Sql.nullableLong(rs, "unit_price_cents");
        Long total = Sql.nullableLong(rs, "total_amount_cents");
        String rejection = rs.getString("rejection_reason");
        return StockReservation.restore(
                new ReservationId(Sql.uuid(rs, "id")),
                new OrderId(Sql.uuid(rs, "order_id")),
                new ProductId(Sql.uuid(rs, "product_id")),
                rs.getInt("quantity"),
                unitPrice == null ? null : new Money(unitPrice, Currency.getInstance(currency)),
                total == null ? null : new Money(total, Currency.getInstance(currency)),
                ReservationStatus.valueOf(rs.getString("status")),
                rejection == null ? null : RejectionReason.valueOf(rejection),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "updated_at"),
                Sql.instant(rs, "confirmed_at"),
                Sql.instant(rs, "released_at"));
    }
}
