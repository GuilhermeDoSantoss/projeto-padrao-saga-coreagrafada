package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyRecord;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.RequestFingerprint;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyAlreadyClaimedException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyStore;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderDomainEvent;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderPlaced;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Use-case logic with in-memory adapters; the SQL behaviour is covered by OrderApiIT. */
class PlaceOrderUseCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID PRODUCT = UUID.fromString("0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33");

    private final InMemoryOrders orders = new InMemoryOrders();
    private final InMemoryKeys keys = new InMemoryKeys();
    private final List<OrderDomainEvent> outbox = new ArrayList<>();
    private final OrderPlacementTransactions transactions = new OrderPlacementTransactions(
            orders, keys, outbox::add, () -> new OrderId(UUID.randomUUID()), Duration.ofDays(7));
    private final PlaceOrderUseCase useCase = new PlaceOrderUseCase(transactions, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void newKeyCreatesOrderKeyAndOutboxEvent() {
        PlaceOrderResult result = useCase.execute(command("key-00000001", 2));

        assertThat(result.replayed()).isFalse();
        assertThat(result.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(result.createdAt()).isEqualTo(NOW);
        assertThat(orders.byId).containsKey(result.orderId());
        assertThat(keys.byKey.get("key-00000001").expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
        assertThat(outbox).singleElement().isInstanceOfSatisfying(OrderPlaced.class, e -> assertThat(e.orderId())
                .isEqualTo(result.orderId()));
    }

    @Test
    void sameKeyAndPayloadReplaysWithoutNewEffects() {
        PlaceOrderResult first = useCase.execute(command("key-00000001", 2));
        PlaceOrderResult second = useCase.execute(command("key-00000001", 2));

        assertThat(second.replayed()).isTrue();
        assertThat(second.orderId()).isEqualTo(first.orderId());
        assertThat(second.createdAt()).isEqualTo(first.createdAt());
        assertThat(second.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(orders.byId).hasSize(1);
        assertThat(outbox).hasSize(1);
    }

    @Test
    void sameKeyWithAnotherPayloadIsAConflict() {
        useCase.execute(command("key-00000001", 2));

        assertThatThrownBy(() -> useCase.execute(command("key-00000001", 3)))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(orders.byId).hasSize(1);
        assertThat(outbox).hasSize(1);
    }

    @Test
    void losingAConcurrentClaimIsAnsweredAsAReplayOfTheWinner() {
        OrderId winner = new OrderId(UUID.randomUUID());
        PlaceOrderCommand command = command("key-00000001", 2);
        keys.raceWinner = new IdempotencyRecord(
                command.idempotencyKey(), command.fingerprint(), winner, NOW, NOW.plusSeconds(60));

        PlaceOrderResult result = useCase.execute(command);

        assertThat(result.replayed()).isTrue();
        assertThat(result.orderId()).isEqualTo(winner);
    }

    @Test
    void losingAConcurrentClaimWithAnotherPayloadIsAConflict() {
        PlaceOrderCommand mine = command("key-00000001", 2);
        PlaceOrderCommand theirs = command("key-00000001", 9);
        keys.raceWinner = new IdempotencyRecord(
                theirs.idempotencyKey(),
                theirs.fingerprint(),
                new OrderId(UUID.randomUUID()),
                NOW,
                NOW.plusSeconds(60));

        assertThatThrownBy(() -> useCase.execute(mine)).isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void fingerprintIgnoresRepresentationButNotValues() {
        RequestFingerprint a = RequestFingerprint.of(
                new CustomerId("c-001"),
                new ProductId(UUID.fromString(PRODUCT.toString().toUpperCase())),
                new Quantity(2),
                PaymentType.PIX);
        RequestFingerprint b = RequestFingerprint.of(
                new CustomerId("c-001"), new ProductId(PRODUCT), new Quantity(2), PaymentType.PIX);
        RequestFingerprint c = RequestFingerprint.of(
                new CustomerId("c-001"), new ProductId(PRODUCT), new Quantity(2), PaymentType.CREDIT_CARD);

        assertThat(a).isEqualTo(b);
        assertThat(a).isNotEqualTo(c);
        assertThat(a.value()).hasSize(64).matches("[0-9a-f]+");
    }

    private static PlaceOrderCommand command(String key, int quantity) {
        return new PlaceOrderCommand(
                new IdempotencyKey(key),
                new CustomerId("demo-customer-001"),
                new ProductId(PRODUCT),
                new Quantity(quantity),
                PaymentType.PIX);
    }

    private static final class InMemoryOrders implements OrderRepository {
        final Map<OrderId, Order> byId = new HashMap<>();

        @Override
        public void add(Order order) {
            byId.put(order.id(), order);
        }

        @Override
        public Optional<Order> findById(OrderId id) {
            return Optional.ofNullable(byId.get(id));
        }
    }

    /** Simulates a concurrent winner: the claim fails and the winner's record becomes visible. */
    private static final class InMemoryKeys implements IdempotencyKeyStore {
        final Map<String, IdempotencyRecord> byKey = new HashMap<>();
        IdempotencyRecord raceWinner;

        @Override
        public Optional<IdempotencyRecord> find(IdempotencyKey key, Instant now) {
            return Optional.ofNullable(byKey.get(key.value()))
                    .filter(r -> !r.expiresAt().isBefore(now));
        }

        @Override
        public void claim(IdempotencyRecord record) {
            if (raceWinner != null) {
                byKey.put(raceWinner.key().value(), raceWinner);
                throw new IdempotencyKeyAlreadyClaimedException(record.key(), null);
            }
            byKey.put(record.key().value(), record);
        }

        @Override
        public int purgeExpired(Instant now, int limit) {
            return 0;
        }
    }
}
