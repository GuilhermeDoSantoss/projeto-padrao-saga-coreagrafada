package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationNotEligibleException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationStatus;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.InsufficientStockException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InventoryUseCasesTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong sequence = new AtomicLong();
    private final InMemoryInventory store = new InMemoryInventory();

    private CreateProductUseCase createProduct;
    private ReserveStockUseCase reserve;
    private ConfirmStockReservationUseCase confirm;
    private ReleaseStockReservationUseCase release;
    private AdjustStockUseCase adjust;
    private ProductId keyboard;

    @BeforeEach
    void setUp() {
        createProduct = new CreateProductUseCase(store, store, this::nextId, clock);
        reserve = new ReserveStockUseCase(store, store, store, store, store, this::nextId, clock);
        confirm = new ConfirmStockReservationUseCase(store, store, store, clock);
        release = new ReleaseStockReservationUseCase(store, store, store, store, clock);
        adjust = new AdjustStockUseCase(new StockAdjustmentTransactions(store, store, this::nextId, clock));
        keyboard = new ProductId(createProduct
                .execute(new CreateProductCommand(new ProductName("Keyboard"), 12_990, 3))
                .productId());
    }

    @Test
    void reservesStockAndRecordsInventoryReserved() {
        OrderId order = order();
        ReservationOutcome outcome = reserve.execute(reserveCommand(order, keyboard, 2));

        assertThat(outcome.result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(outcome.status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(balances(keyboard)).containsExactly(1, 2, 0);
        assertThat(store.events).singleElement().satisfies(event -> {
            assertThat(event.type()).isEqualTo("inventory.reserved");
            assertThat(event.detail()).isEqualTo("demo-customer-001/PIX");
        });
    }

    @Test
    void insufficientStockIsADurableRejectionWithoutMovingBalances() {
        ReservationOutcome outcome = reserve.execute(reserveCommand(order(), keyboard, 4));

        assertThat(outcome.status()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(balances(keyboard)).containsExactly(3, 0, 0);
        assertThat(store.events).singleElement().satisfies(event -> {
            assertThat(event.type()).isEqualTo("inventory.insufficient-stock");
            assertThat(event.detail()).isEqualTo("INSUFFICIENT_STOCK");
        });
    }

    @Test
    void anUnknownProductIsRejectedWithoutLockingAnything() {
        ReservationOutcome outcome = reserve.execute(reserveCommand(order(), new ProductId(UUID.randomUUID()), 1));

        assertThat(outcome.status()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(store.locks).isEmpty();
        assertThat(store.events.getFirst().detail()).isEqualTo(RejectionReason.PRODUCT_NOT_FOUND.name());
    }

    @Test
    void aRepeatedEventIsADuplicate() {
        ReserveStockCommand command = reserveCommand(order(), keyboard, 1);
        reserve.execute(command);

        assertThatThrownBy(() -> reserve.execute(command)).isInstanceOf(DuplicateEventException.class);
        assertThat(balances(keyboard)).containsExactly(2, 1, 0);
    }

    @Test
    void aSecondEventForTheSameOrderNeverTakesASecondDecision() {
        OrderId order = order();
        reserve.execute(reserveCommand(order, keyboard, 1));

        ReservationOutcome same = reserve.execute(reserveCommand(order, keyboard, 1));
        ReservationOutcome different = reserve.execute(reserveCommand(order, keyboard, 2));

        assertThat(same.result()).isEqualTo(TransitionResult.NO_OP);
        assertThat(different.result()).isEqualTo(TransitionResult.ANOMALY);
        assertThat(balances(keyboard)).containsExactly(2, 1, 0);
        assertThat(store.events).hasSize(1);
        assertThat(store.inbox.values())
                .containsExactlyInAnyOrder(TransitionResult.APPLIED, TransitionResult.NO_OP, TransitionResult.ANOMALY);
    }

    @Test
    void confirmationMovesReservedToSoldWithoutAnEventAndLocksStockBeforeTheReservation() {
        OrderId order = order();
        ReservationId reservation = reservationOf(order, 2);
        store.locks.clear();

        ReservationOutcome outcome = confirm.execute(eventCommand(order, reservation, "orders.confirmed"));

        assertThat(outcome.result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(balances(keyboard)).containsExactly(1, 0, 2);
        assertThat(store.events).hasSize(1); // only inventory.reserved
        assertThat(store.locks).containsExactly("stock:" + keyboard, "reservation:" + order);
    }

    @Test
    void compensationReturnsTheUnitsExactlyOnceAndRecordsInventoryReleased() {
        OrderId order = order();
        ReservationId reservation = reservationOf(order, 2);
        UUID payment = UUID.randomUUID();

        ReservationOutcome first = release.execute(eventCommand(order, reservation, "payments.denied", payment));
        ReservationOutcome second = release.execute(eventCommand(order, reservation, "payments.denied", payment));

        assertThat(first.result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(second.result()).isEqualTo(TransitionResult.NO_OP);
        assertThat(balances(keyboard)).containsExactly(3, 0, 0);
        assertThat(store.events)
                .extracting(InMemoryInventory.Recorded::type)
                .containsExactly("inventory.reserved", "inventory.released");
        assertThat(store.events.getLast().detail()).isEqualTo(payment.toString());
    }

    @Test
    void aConfirmedReservationIsNeverReleasedAndViceVersa() {
        OrderId confirmedOrder = order();
        ReservationId confirmed = reservationOf(confirmedOrder, 1);
        confirm.execute(eventCommand(confirmedOrder, confirmed, "orders.confirmed"));
        OrderId releasedOrder = order();
        ReservationId released = reservationOf(releasedOrder, 1);
        release.execute(eventCommand(releasedOrder, released, "payments.denied"));

        assertThat(release.execute(eventCommand(confirmedOrder, confirmed, "payments.denied"))
                        .result())
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(confirm.execute(eventCommand(releasedOrder, released, "orders.confirmed"))
                        .result())
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(balances(keyboard)).containsExactly(2, 0, 1);
    }

    @Test
    void aMissingReservationIsNeverTreatedAsPermissionToCompensate() {
        assertThatThrownBy(() ->
                        release.execute(eventCommand(order(), new ReservationId(UUID.randomUUID()), "payments.denied")))
                .isInstanceOf(ReservationNotFoundException.class);
        assertThat(balances(keyboard)).containsExactly(3, 0, 0);
    }

    @Test
    void anEventNamingAnotherReservationIsRejected() {
        OrderId order = order();
        reservationOf(order, 1);

        assertThatThrownBy(() ->
                        confirm.execute(eventCommand(order, new ReservationId(UUID.randomUUID()), "orders.confirmed")))
                .isInstanceOf(ReservationMismatchException.class);
    }

    @Test
    void aDenialForAnotherAmountIsRejectedWithoutCompensating() {
        OrderId order = order();
        ReservationId reservation = reservationOf(order, 2); // 2 x 12_990
        ReservationEventCommand denial = new ReservationEventCommand(
                receipt("payments.denied", order), order, reservation, UUID.randomUUID(), Money.brl(1));

        assertThatThrownBy(() -> release.execute(denial)).isInstanceOf(ReservationMismatchException.class);
        assertThat(balances(keyboard)).containsExactly(1, 2, 0);
        assertThat(release.execute(new ReservationEventCommand(
                                receipt("payments.denied", order),
                                order,
                                reservation,
                                UUID.randomUUID(),
                                Money.brl(25_980)))
                        .result())
                .isEqualTo(TransitionResult.APPLIED);
    }

    @Test
    void aRejectedDecisionCannotBeMoved() {
        OrderId order = order();
        ReservationOutcome rejected = reserve.execute(reserveCommand(order, new ProductId(UUID.randomUUID()), 1));

        assertThatThrownBy(() -> release.execute(
                        eventCommand(order, new ReservationId(rejected.reservationId()), "payments.denied")))
                .isInstanceOf(ReservationNotEligibleException.class);
    }

    @Test
    void adjustmentIsIdempotentPerKey() {
        IdempotencyKey key = new IdempotencyKey("adjust-key-0001");
        AdjustStockResult first = adjust.execute(new AdjustStockCommand(key, keyboard, 5, "restock"));
        AdjustStockResult replay = adjust.execute(new AdjustStockCommand(key, keyboard, 5, " restock "));

        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.adjustmentId()).isEqualTo(first.adjustmentId());
        assertThat(replay.available()).isEqualTo(8);
        assertThat(balances(keyboard)).containsExactly(8, 0, 0);
        assertThatThrownBy(() -> adjust.execute(new AdjustStockCommand(key, keyboard, 6, "restock")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void aRemovalLargerThanAvailableIsRefused() {
        assertThatThrownBy(() -> adjust.execute(
                        new AdjustStockCommand(new IdempotencyKey("adjust-key-0002"), keyboard, -4, "damaged")))
                .isInstanceOf(InsufficientStockException.class);
        assertThatThrownBy(() -> adjust.execute(new AdjustStockCommand(
                        new IdempotencyKey("adjust-key-0003"), new ProductId(UUID.randomUUID()), 1, "x")))
                .isInstanceOf(ProductNotFoundException.class);
        assertThat(store.adjustments).isEmpty();
    }

    private ReservationId reservationOf(OrderId order, int quantity) {
        return new ReservationId(
                reserve.execute(reserveCommand(order, keyboard, quantity)).reservationId());
    }

    private ReserveStockCommand reserveCommand(OrderId order, ProductId product, int quantity) {
        return new ReserveStockCommand(
                receipt("orders.created", order), order, product, quantity, "demo-customer-001", "PIX");
    }

    private ReservationEventCommand eventCommand(OrderId order, ReservationId reservation, String type) {
        return eventCommand(order, reservation, type, UUID.randomUUID());
    }

    private ReservationEventCommand eventCommand(OrderId order, ReservationId reservation, String type, UUID payment) {
        return new ReservationEventCommand(receipt(type, order), order, reservation, payment);
    }

    private static EventReceipt receipt(String type, OrderId order) {
        return new EventReceipt("inventory-service." + type, UUID.randomUUID(), type, order.value());
    }

    private int[] balances(ProductId id) {
        var stock = store.stock(id);
        return new int[] {stock.available(), stock.reserved(), stock.sold()};
    }

    private static OrderId order() {
        return new OrderId(UUID.randomUUID());
    }

    private UUID nextId() {
        return new UUID(0x0193_0000_0000_7000L, sequence.incrementAndGet());
    }
}
