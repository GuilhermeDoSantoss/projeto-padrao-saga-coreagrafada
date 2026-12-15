package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.CancelOrderOnRejectedReservationUseCase.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CancellationReason;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Money;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderConfirmed;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderDomainEvent;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.TransitionResult;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The four saga use cases of Orders on in-memory ports: inbox first, lock, transition, outbox with causation. */
class OrderSagaUseCasesTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Money TOTAL = Money.of(24_980, "BRL");

    private final InMemoryOrders orders = new InMemoryOrders();
    private final FakeInbox inbox = new FakeInbox();
    private final List<Recorded> outbox = new ArrayList<>();
    private final OrderEventOutbox outboxPort = (event, causation) -> outbox.add(new Recorded(event, causation));
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final ConfirmOrderUseCase confirm = new ConfirmOrderUseCase(inbox, orders, outboxPort, clock);
    private final BeginOrderCancellationUseCase begin =
            new BeginOrderCancellationUseCase(inbox, orders, outboxPort, clock);
    private final CompleteOrderCancellationUseCase complete =
            new CompleteOrderCancellationUseCase(inbox, orders, outboxPort, clock);
    private final CancelOrderOnRejectedReservationUseCase reject =
            new CancelOrderOnRejectedReservationUseCase(inbox, orders, outboxPort, clock);

    private OrderId order;
    private final PaymentId payment = new PaymentId(UUID.randomUUID());
    private final ReservationId reservation = new ReservationId(UUID.randomUUID());

    @BeforeEach
    void placeOrder() {
        Order placed = Order.place(
                new OrderId(UUID.randomUUID()),
                new CustomerId("demo-customer-001"),
                new ProductId(UUID.randomUUID()),
                new Quantity(2),
                PaymentType.PIX,
                NOW.minusSeconds(5));
        placed.pullDomainEvents();
        orders.add(placed);
        order = placed.id();
    }

    @Test
    void authorizationConfirmsAndRecordsOrdersConfirmedCausedByTheConsumedEvent() {
        EventReceipt receipt = receipt("payments.authorized");

        SagaEventOutcome outcome = confirm.execute(receipt, order, payment, reservation, TOTAL);

        assertThat(outcome.result()).isEqualTo(TransitionResult.APPLIED);
        assertThat(orders.get(order).status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(orders.get(order).snapshot().totalAmount()).isEqualTo(TOTAL);
        assertThat(outbox).singleElement().satisfies(r -> {
            assertThat(r.causation()).isEqualTo(receipt.eventId());
            assertThat(r.event()).isInstanceOfSatisfying(OrderConfirmed.class, e -> {
                assertThat(e.paymentId()).isEqualTo(payment);
                assertThat(e.reservationId()).isEqualTo(reservation);
            });
        });
        assertThat(inbox.outcomes).isEmpty(); // APPLIED is the default of the inbox row
    }

    @Test
    void deniedThenReleasedCancelsOnlyAfterTheEvidenceOfTheCompensation() {
        assertThat(begin.execute(receipt("payments.denied"), order, payment, reservation)
                        .status())
                .isEqualTo(OrderStatus.CANCELLATION_PENDING);
        SagaEventOutcome done = complete.execute(receipt("inventory.released"), order, payment, reservation, NOW);

        assertThat(done.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.get(order).snapshot().cancellationReason()).isEqualTo(CancellationReason.PAYMENT_DENIED);
        assertThat(orders.get(order).snapshot().stockReleasedAt()).isEqualTo(NOW);
        assertThat(outbox).as("a cancellation publishes nothing in v1").isEmpty();
    }

    @Test
    void aTerminalTransitionReportsTheSagaDurationFromTheDurableTimestamps() {
        SagaEventOutcome confirmed =
                confirm.execute(receipt("payments.authorized"), order, payment, reservation, TOTAL);

        // placed at NOW - 5s, confirmed at NOW (the clock of the transition, stored as updated_at)
        assertThat(confirmed.completion()).hasValueSatisfying(completion -> {
            assertThat(completion.outcome()).isEqualTo("CONFIRMED");
            assertThat(completion.duration()).isEqualTo(java.time.Duration.ofSeconds(5));
        });
        assertThat(confirm.execute(receipt("payments.authorized"), order, payment, reservation, TOTAL)
                        .completion())
                .as("a redelivered fact (NO_OP) never measures the saga again")
                .isEmpty();
    }

    @Test
    void onlyTheTransitionThatEndsTheSagaCompletesIt() {
        SagaEventOutcome pending = begin.execute(receipt("payments.denied"), order, payment, reservation);
        assertThat(pending.completion())
                .as("CANCELLATION_PENDING is not terminal")
                .isEmpty();

        SagaEventOutcome cancelled = complete.execute(receipt("inventory.released"), order, payment, reservation, NOW);
        assertThat(cancelled.completion()).hasValueSatisfying(completion -> assertThat(completion.outcome())
                .isEqualTo("CANCELLED_PAYMENT_DENIED"));
    }

    @Test
    void aRejectedReservationCompletesTheSagaWithItsReason() {
        SagaEventOutcome cancelled = reject.execute(
                receipt("inventory.insufficient-stock"),
                order,
                CancelOrderOnRejectedReservationUseCase.RejectionReason.INSUFFICIENT_STOCK);
        assertThat(cancelled.completion()).hasValueSatisfying(completion -> assertThat(completion.outcome())
                .isEqualTo("CANCELLED_INSUFFICIENT_STOCK"));
    }

    @Test
    void releaseBeforeDenialCancelsAndTheLateDenialIsANoOp() {
        complete.execute(receipt("inventory.released"), order, payment, reservation, NOW);
        EventReceipt lateDenial = receipt("payments.denied");

        SagaEventOutcome outcome = begin.execute(lateDenial, order, payment, reservation);

        assertThat(outcome.result()).isEqualTo(TransitionResult.NO_OP);
        assertThat(outcome.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(inbox.outcomes).containsEntry(lateDenial.eventId(), TransitionResult.NO_OP);
    }

    @Test
    void lateAuthorizationAfterCancellationIsAnAnomalyAndNeverConfirms() {
        begin.execute(receipt("payments.denied"), order, payment, reservation);
        complete.execute(receipt("inventory.released"), order, payment, reservation, NOW);
        EventReceipt late = receipt("payments.authorized");

        SagaEventOutcome outcome = confirm.execute(late, order, payment, reservation, TOTAL);

        assertThat(outcome.result()).isEqualTo(TransitionResult.ANOMALY);
        assertThat(orders.get(order).status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(outbox).isEmpty();
        assertThat(inbox.outcomes).containsEntry(late.eventId(), TransitionResult.ANOMALY);
    }

    @Test
    void lateDenialAfterConfirmationIsAnAnomaly() {
        confirm.execute(receipt("payments.authorized"), order, payment, reservation, TOTAL);

        assertThat(begin.execute(receipt("payments.denied"), order, payment, reservation)
                        .result())
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(complete.execute(receipt("inventory.released"), order, payment, reservation, NOW)
                        .result())
                .isEqualTo(TransitionResult.ANOMALY);
        assertThat(orders.get(order).status()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void rejectionMapsCatalogReasonsToProductUnavailable() {
        SagaEventOutcome outcome =
                reject.execute(receipt("inventory.insufficient-stock"), order, RejectionReason.PRODUCT_INACTIVE);

        assertThat(outcome.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.get(order).snapshot().cancellationReason()).isEqualTo(CancellationReason.PRODUCT_UNAVAILABLE);
        assertThat(RejectionReason.INSUFFICIENT_STOCK.toCancellationReason())
                .isEqualTo(CancellationReason.INSUFFICIENT_STOCK);
        assertThat(RejectionReason.PRODUCT_NOT_FOUND.toCancellationReason())
                .isEqualTo(CancellationReason.PRODUCT_UNAVAILABLE);
    }

    @Test
    void duplicateDeliveryStopsAtTheInboxBeforeTouchingTheOrder() {
        EventReceipt receipt = receipt("payments.authorized");
        confirm.execute(receipt, order, payment, reservation, TOTAL);

        assertThatThrownBy(() -> confirm.execute(receipt, order, payment, reservation, TOTAL))
                .isInstanceOf(DuplicateEventException.class);
        assertThat(outbox).hasSize(1);
    }

    @Test
    void unknownOrderIsASemanticErrorAndCreatesNothing() {
        OrderId unknown = new OrderId(UUID.randomUUID());

        assertThatThrownBy(() -> confirm.execute(receipt("payments.authorized"), unknown, payment, reservation, TOTAL))
                .isInstanceOf(OrderNotFoundException.class);
        assertThat(orders.byId).doesNotContainKey(unknown);
        assertThat(outbox).isEmpty();
    }

    private EventReceipt receipt(String topic) {
        return new EventReceipt("orders-service." + topic, UUID.randomUUID(), topic, order.value());
    }

    private record Recorded(OrderDomainEvent event, UUID causation) {}

    private static final class FakeInbox implements ProcessedEvents {
        final Set<String> seen = new HashSet<>();
        final Map<UUID, TransitionResult> outcomes = new HashMap<>();

        @Override
        public void register(EventReceipt receipt, OrderId orderId) {
            if (!seen.add(receipt.consumer() + "/" + receipt.eventId())) {
                throw new DuplicateEventException(receipt.consumer(), receipt.eventId(), null);
            }
        }

        @Override
        public void recordOutcome(EventReceipt receipt, TransitionResult outcome) {
            outcomes.put(receipt.eventId(), outcome);
        }
    }
}
