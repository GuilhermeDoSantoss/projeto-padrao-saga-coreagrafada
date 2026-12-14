package io.github.guilhermedosantoss.sagacommerce.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationNotEligibleException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationStatus;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockReservationTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");
    private static final Instant T1 = T0.plusSeconds(1);
    private static final Product PRODUCT =
            Product.create(new ProductId(UUID.randomUUID()), new ProductName("Keyboard"), Money.brl(12_990), T0);

    @Test
    void anAcceptedReservationSnapshotsPriceAndTotal() {
        StockReservation reservation = reserved();

        assertThat(reservation.status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(reservation.unitPrice()).isEqualTo(Money.brl(12_990));
        assertThat(reservation.totalAmount()).isEqualTo(Money.brl(25_980));
        assertThat(reservation.rejectionReason()).isNull();
    }

    @Test
    void aRejectedDecisionHasAReasonAndNoPrice() {
        StockReservation reservation = StockReservation.reject(
                id(), order(), new ProductId(UUID.randomUUID()), 3, RejectionReason.PRODUCT_NOT_FOUND, T0);

        assertThat(reservation.status()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(reservation.rejectionReason()).isEqualTo(RejectionReason.PRODUCT_NOT_FOUND);
        assertThat(reservation.unitPrice()).isNull();
        assertThat(reservation.totalAmount()).isNull();
    }

    @Test
    void reservedToConfirmedIsAppliedOnceThenANoOp() {
        StockReservation reservation = reserved();

        assertThat(reservation.confirm(T1)).isEqualTo(TransitionResult.APPLIED);
        assertThat(reservation.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservation.confirmedAt()).isEqualTo(T1);
        assertThat(reservation.confirm(T1.plusSeconds(1))).isEqualTo(TransitionResult.NO_OP);
        assertThat(reservation.confirmedAt()).isEqualTo(T1);
    }

    @Test
    void reservedToReleasedIsAppliedOnceThenANoOp() {
        StockReservation reservation = reserved();

        assertThat(reservation.release(T1)).isEqualTo(TransitionResult.APPLIED);
        assertThat(reservation.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(reservation.releasedAt()).isEqualTo(T1);
        assertThat(reservation.release(T1.plusSeconds(1))).isEqualTo(TransitionResult.NO_OP);
    }

    @Test
    void aConfirmedReservationIsNeverReleased() {
        StockReservation reservation = reserved();
        reservation.confirm(T1);

        assertThat(reservation.release(T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(reservation.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservation.releasedAt()).isNull();
    }

    @Test
    void aReleasedReservationIsNeverConfirmed() {
        StockReservation reservation = reserved();
        reservation.release(T1);

        assertThat(reservation.confirm(T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(reservation.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(reservation.confirmedAt()).isNull();
    }

    @Test
    void aRejectedDecisionCanNeitherBeConfirmedNorReleased() {
        StockReservation reservation =
                StockReservation.reject(id(), order(), PRODUCT.id(), 2, RejectionReason.INSUFFICIENT_STOCK, T0);

        assertThatThrownBy(() -> reservation.confirm(T1)).isInstanceOf(ReservationNotEligibleException.class);
        assertThatThrownBy(() -> reservation.release(T1)).isInstanceOf(ReservationNotEligibleException.class);
        assertThat(reservation.status()).isEqualTo(ReservationStatus.REJECTED);
    }

    @Test
    void restoreRefusesInconsistentSnapshots() {
        assertThatThrownBy(() -> StockReservation.restore(
                        id(),
                        order(),
                        PRODUCT.id(),
                        2,
                        Money.brl(100),
                        Money.brl(150),
                        ReservationStatus.RESERVED,
                        null,
                        T0,
                        T0,
                        null,
                        null))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> StockReservation.restore(
                        id(),
                        order(),
                        PRODUCT.id(),
                        2,
                        null,
                        null,
                        ReservationStatus.REJECTED,
                        null,
                        T0,
                        T0,
                        null,
                        null))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> StockReservation.restore(
                        id(),
                        order(),
                        PRODUCT.id(),
                        2,
                        Money.brl(100),
                        Money.brl(200),
                        ReservationStatus.CONFIRMED,
                        RejectionReason.INSUFFICIENT_STOCK,
                        T0,
                        T0,
                        null,
                        null))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() ->
                        StockReservation.reject(id(), order(), PRODUCT.id(), 0, RejectionReason.INSUFFICIENT_STOCK, T0))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void matchesComparesProductAndQuantity() {
        StockReservation reservation = reserved();

        assertThat(reservation.matches(PRODUCT.id(), 2)).isTrue();
        assertThat(reservation.matches(PRODUCT.id(), 3)).isFalse();
        assertThat(reservation.matches(new ProductId(UUID.randomUUID()), 2)).isFalse();
    }

    private static StockReservation reserved() {
        return StockReservation.reserve(id(), order(), PRODUCT, 2, T0);
    }

    private static ReservationId id() {
        return new ReservationId(UUID.randomUUID());
    }

    private static OrderId order() {
        return new OrderId(UUID.randomUUID());
    }
}
