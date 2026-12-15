package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class OrderTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");
    private static final Instant T1 = T0.plusSeconds(5);
    private static final PaymentId PAYMENT = new PaymentId(UUID.randomUUID());
    private static final ReservationId RESERVATION = new ReservationId(UUID.randomUUID());
    private static final PaymentId OTHER_PAYMENT = new PaymentId(UUID.randomUUID());
    private static final Money TOTAL = Money.of(5_980, "BRL");

    @Test
    void placeCreatesAPendingOrderAndRecordsOrderPlaced() {
        Order order = pending();

        assertThat(order.status()).isEqualTo(OrderStatus.PENDING);
        OrderSnapshot s = order.snapshot();
        assertThat(s.createdAt()).isEqualTo(T0);
        assertThat(s.updatedAt()).isEqualTo(T0);
        assertThat(s.paymentOutcome()).isNull();
        assertThat(order.pullDomainEvents()).singleElement().isInstanceOfSatisfying(OrderPlaced.class, e -> {
            assertThat(e.orderId()).isEqualTo(order.id());
            assertThat(e.quantity()).isEqualTo(new Quantity(2));
            assertThat(e.occurredAt()).isEqualTo(T0);
        });
        assertThat(order.pullDomainEvents()).as("events are drained once").isEmpty();
    }

    @Test
    void authorizedPaymentConfirmsAndRecordsOrderConfirmed() {
        Order order = pending();
        order.pullDomainEvents();

        assertThat(order.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1)).isEqualTo(TransitionResult.APPLIED);

        OrderSnapshot s = order.snapshot();
        assertThat(s.status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(s.paymentOutcome()).isEqualTo(PaymentOutcome.AUTHORIZED);
        assertThat(s.totalAmount()).isEqualTo(TOTAL);
        assertThat(s.confirmedAt()).isEqualTo(T1);
        assertThat(order.pullDomainEvents()).singleElement().isInstanceOf(OrderConfirmed.class);
    }

    @Test
    void deniedPaymentOnlyStartsTheCancellation() {
        Order order = pending();

        assertThat(order.onPaymentDenied(PAYMENT, RESERVATION, T1)).isEqualTo(TransitionResult.APPLIED);

        assertThat(order.status())
                .as("INV-07: not CANCELLED before the release")
                .isEqualTo(OrderStatus.CANCELLATION_PENDING);
        assertThat(order.snapshot().paymentOutcome()).isEqualTo(PaymentOutcome.DENIED);
        assertThat(order.snapshot().cancellationReason()).isNull();
    }

    @Test
    void stockReleaseCompletesTheCancellationInBothArrivalOrders() {
        Order deniedFirst = pending();
        deniedFirst.onPaymentDenied(PAYMENT, RESERVATION, T1);
        Order releasedFirst = pending(); // inventory.released overtook payments.denied

        assertThat(deniedFirst.onStockReleased(PAYMENT, RESERVATION, T1, T1)).isEqualTo(TransitionResult.APPLIED);
        assertThat(releasedFirst.onStockReleased(PAYMENT, RESERVATION, T1, T1)).isEqualTo(TransitionResult.APPLIED);
        assertThat(releasedFirst.onPaymentDenied(PAYMENT, RESERVATION, T1))
                .as("late denial")
                .isEqualTo(TransitionResult.NO_OP);

        for (Order order : new Order[] {deniedFirst, releasedFirst}) {
            OrderSnapshot s = order.snapshot();
            assertThat(s.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(s.cancellationReason()).isEqualTo(CancellationReason.PAYMENT_DENIED);
            assertThat(s.stockReleasedAt()).isEqualTo(T1);
            assertThat(s.paymentOutcome()).isEqualTo(PaymentOutcome.DENIED);
        }
    }

    @Test
    void rejectedReservationCancelsWithoutCompensation() {
        Order order = pending();

        assertThat(order.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1))
                .isEqualTo(TransitionResult.APPLIED);
        assertThat(order.snapshot().cancellationReason()).isEqualTo(CancellationReason.INSUFFICIENT_STOCK);
        assertThatThrownBy(() -> pending().onReservationRejected(CancellationReason.PAYMENT_DENIED, T1))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void anAuthorizationMustCarryAPositiveTotal() {
        Order order = pending();

        // the CHECK ck_orders_amount_positive would reject it at commit; the domain rejects it first
        assertThatThrownBy(() -> order.onPaymentAuthorized(PAYMENT, RESERVATION, Money.of(0, "BRL"), T1))
                .isInstanceOf(DomainValidationException.class);
        assertThat(order.status()).isEqualTo(OrderStatus.PENDING);
    }

    /** state-machines.md §1: every (state, event) pair outside the happy transitions. */
    static Stream<Arguments> guardedTransitions() {
        Function<Order, TransitionResult> authorized = o -> o.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1);
        Function<Order, TransitionResult> denied = o -> o.onPaymentDenied(PAYMENT, RESERVATION, T1);
        Function<Order, TransitionResult> released = o -> o.onStockReleased(PAYMENT, RESERVATION, T1, T1);
        Function<Order, TransitionResult> rejected =
                o -> o.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1);
        return Stream.of(
                Arguments.of(OrderStatus.CONFIRMED, "authorized", authorized, TransitionResult.NO_OP),
                Arguments.of(OrderStatus.CONFIRMED, "denied", denied, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CONFIRMED, "released", released, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CONFIRMED, "rejected", rejected, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CANCELLATION_PENDING, "authorized", authorized, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CANCELLATION_PENDING, "denied", denied, TransitionResult.NO_OP),
                Arguments.of(OrderStatus.CANCELLATION_PENDING, "rejected", rejected, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CANCELLED, "authorized", authorized, TransitionResult.ANOMALY),
                // the CANCELLED fixture is a rejected reservation: no payment could exist, so payment facts are
                // anomalies
                Arguments.of(OrderStatus.CANCELLED, "denied", denied, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CANCELLED, "released", released, TransitionResult.ANOMALY),
                Arguments.of(OrderStatus.CANCELLED, "rejected", rejected, TransitionResult.NO_OP));
    }

    @ParameterizedTest(name = "{0} + {1} -> {3}")
    @MethodSource("guardedTransitions")
    void guardedTransitionsLeaveTheOrderUntouched(
            OrderStatus state, String event, Function<Order, TransitionResult> transition, TransitionResult expected) {
        Order order = inState(state);
        OrderSnapshot before = order.snapshot();
        order.pullDomainEvents();

        assertThat(transition.apply(order)).isEqualTo(expected);

        assertThat(order.snapshot()).isEqualTo(before);
        assertThat(order.pullDomainEvents()).isEmpty();
    }

    @Test
    void factsAboutAnotherPaymentAreAnomaliesAndNeverCancel() {
        Order cancelling = pending();
        cancelling.onPaymentDenied(PAYMENT, RESERVATION, T1);
        Order confirmed = pending();
        confirmed.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1);

        assertThat(cancelling.onStockReleased(OTHER_PAYMENT, RESERVATION, T1, T1))
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(cancelling.status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);
        assertThat(cancelling.onPaymentDenied(OTHER_PAYMENT, RESERVATION, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(confirmed.onPaymentAuthorized(OTHER_PAYMENT, RESERVATION, TOTAL, T1))
                .isEqualTo(TransitionResult.ANOMALY);
    }

    @Test
    void paymentFactsForAnOrderWhoseReservationWasRejectedAreAnomalies() {
        Order rejected = pending();
        rejected.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1);

        assertThat(rejected.onPaymentDenied(PAYMENT, RESERVATION, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(rejected.onStockReleased(PAYMENT, RESERVATION, T1, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(rejected.snapshot().cancellationReason()).isEqualTo(CancellationReason.INSUFFICIENT_STOCK);
    }

    @Test
    void repeatedFactsAboutACompensatedCancellationAreNoOps() {
        Order cancelled = pending();
        cancelled.onPaymentDenied(PAYMENT, RESERVATION, T1);
        cancelled.onStockReleased(PAYMENT, RESERVATION, T1, T1);
        OrderSnapshot before = cancelled.snapshot();

        assertThat(cancelled.onPaymentDenied(PAYMENT, RESERVATION, T1)).isEqualTo(TransitionResult.NO_OP);
        assertThat(cancelled.onStockReleased(PAYMENT, RESERVATION, T1, T1)).isEqualTo(TransitionResult.NO_OP);
        assertThat(cancelled.snapshot()).isEqualTo(before);
    }

    @Test
    void aRejectionForAnOrderCancelledAfterAPaymentDenialIsAnAnomaly() {
        // audit D2: that order had a reservation (it was released), so "no stock" contradicts its history
        Order compensated = pending();
        compensated.onPaymentDenied(PAYMENT, RESERVATION, T1);
        compensated.onStockReleased(PAYMENT, RESERVATION, T1, T1);
        OrderSnapshot before = compensated.snapshot();

        assertThat(compensated.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1))
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(compensated.snapshot()).isEqualTo(before);
        Order rejected = pending();
        rejected.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1);
        assertThat(rejected.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1))
                .as("the same rejection again is a repeat")
                .isEqualTo(TransitionResult.NO_OP);
    }

    @Test
    void factsAboutTheRecordedPaymentButAnotherReservationAreAnomalies() {
        // audit D3: the payment matches, the reservation does not: a contradiction, not a repeat
        ReservationId other = new ReservationId(UUID.randomUUID());
        Order confirmed = pending();
        confirmed.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1);
        Order cancelling = pending();
        cancelling.onPaymentDenied(PAYMENT, RESERVATION, T1);
        Order cancelled = pending();
        cancelled.onPaymentDenied(PAYMENT, RESERVATION, T1);
        cancelled.onStockReleased(PAYMENT, RESERVATION, T1, T1);

        assertThat(confirmed.onPaymentAuthorized(PAYMENT, other, TOTAL, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(cancelling.onPaymentDenied(PAYMENT, other, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(cancelled.onPaymentDenied(PAYMENT, other, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(cancelled.onStockReleased(PAYMENT, other, T1, T1)).isEqualTo(TransitionResult.ANOMALY);
        assertThat(confirmed.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1))
                .as("the exact same fact is still a repeat")
                .isEqualTo(TransitionResult.NO_OP);
    }

    @Test
    void releaseOfAnotherReservationNeverCompletesTheCancellation() {
        Order cancelling = pending();
        cancelling.onPaymentDenied(PAYMENT, RESERVATION, T1);

        assertThat(cancelling.onStockReleased(PAYMENT, new ReservationId(UUID.randomUUID()), T1, T1))
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(cancelling.status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);
    }

    @Test
    void confirmationRecordsTheReservationAndTransitionsKeepStalledSince() {
        Instant stalled = T0.plusSeconds(120);
        OrderSnapshot base = pending().snapshot();
        Order order = Order.restore(new OrderSnapshot(
                base.id(),
                base.customerId(),
                base.productId(),
                base.quantity(),
                base.paymentType(),
                base.status(),
                null,
                null,
                null,
                null,
                null,
                null,
                stalled,
                base.createdAt(),
                base.updatedAt(),
                null,
                null));

        order.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1);

        assertThat(order.snapshot().reservationId()).isEqualTo(RESERVATION);
        assertThat(order.snapshot().stalledSince())
                .as("owned by the reconciliation, never reset by a transition")
                .isEqualTo(stalled);
        assertThat(order.pullDomainEvents())
                .singleElement()
                .isInstanceOfSatisfying(
                        OrderConfirmed.class, e -> assertThat(e.reservationId()).isEqualTo(RESERVATION));
    }

    @Test
    void restoreRejectsSnapshotsThatBreakInvariants() {
        OrderSnapshot base = pending().snapshot();

        assertThatIllegalStateException()
                .as("INV-06")
                .isThrownBy(() -> Order.restore(with(base, OrderStatus.CONFIRMED, null, null)))
                .withMessageContaining("INV-06");
        assertThatIllegalStateException()
                .isThrownBy(() -> Order.restore(with(base, OrderStatus.CANCELLED, null, null)));
        assertThatIllegalStateException()
                .as("INV-07")
                .isThrownBy(
                        () -> Order.restore(with(base, OrderStatus.CANCELLED, CancellationReason.PAYMENT_DENIED, null)))
                .withMessageContaining("INV-07");
        assertThat(Order.restore(base).snapshot()).isEqualTo(base);
    }

    /** D2 (review B): CANCELLATION_PENDING is only reached through a denial, which names its payment. */
    @Test
    void cancellationPendingRequiresTheDeniedPaymentAndTheReservation() {
        OrderSnapshot base = pending().snapshot();

        assertThatIllegalStateException()
                .isThrownBy(() -> Order.restore(with(base, OrderStatus.CANCELLATION_PENDING, null, null)))
                .withMessageContaining("INV-14");
        OrderSnapshot denied = inState(OrderStatus.CANCELLATION_PENDING).snapshot();
        assertThat(Order.restore(denied).status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);
    }

    private static Order pending() {
        return Order.place(
                new OrderId(UUID.randomUUID()),
                new CustomerId("demo-customer-001"),
                new ProductId(UUID.randomUUID()),
                new Quantity(2),
                PaymentType.PIX,
                T0);
    }

    private static Order inState(OrderStatus state) {
        Order order = pending();
        switch (state) {
            case PENDING -> {}
            case CONFIRMED -> order.onPaymentAuthorized(PAYMENT, RESERVATION, TOTAL, T1);
            case CANCELLATION_PENDING -> order.onPaymentDenied(PAYMENT, RESERVATION, T1);
            case CANCELLED -> order.onReservationRejected(CancellationReason.INSUFFICIENT_STOCK, T1);
        }
        return order;
    }

    private static OrderSnapshot with(
            OrderSnapshot s, OrderStatus status, CancellationReason reason, Instant released) {
        return new OrderSnapshot(
                s.id(),
                s.customerId(),
                s.productId(),
                s.quantity(),
                s.paymentType(),
                status,
                reason,
                s.paymentOutcome(),
                s.paymentId(),
                s.reservationId(),
                s.totalAmount(),
                released,
                s.stalledSince(),
                s.createdAt(),
                s.updatedAt(),
                s.confirmedAt(),
                s.cancelledAt());
    }
}
