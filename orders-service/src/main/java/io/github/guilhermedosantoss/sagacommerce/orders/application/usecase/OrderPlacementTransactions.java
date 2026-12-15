package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyRecord;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyStore;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderIdGenerator;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two local transactions of order placement. Kept apart from {@link PlaceOrderUseCase} so that a
 * key-claim conflict rolls back the whole creation and the replay runs in a fresh transaction that
 * sees the winner's committed row (READ COMMITTED).
 */
public class OrderPlacementTransactions {

    private final OrderRepository orders;
    private final IdempotencyKeyStore idempotencyKeys;
    private final OrderEventOutbox outbox;
    private final OrderIdGenerator ids;
    private final Duration keyRetention;

    public OrderPlacementTransactions(
            OrderRepository orders,
            IdempotencyKeyStore idempotencyKeys,
            OrderEventOutbox outbox,
            OrderIdGenerator ids,
            Duration keyRetention) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.idempotencyKeys = Objects.requireNonNull(idempotencyKeys, "idempotencyKeys");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.keyRetention = Objects.requireNonNull(keyRetention, "keyRetention");
        if (keyRetention.isNegative() || keyRetention.isZero()) {
            throw new IllegalArgumentException("key retention must be positive");
        }
    }

    /**
     * Returns the original result if the key already created an order.
     *
     * @throws IdempotencyKeyReusedException if the key was used with another payload
     */
    @Transactional(readOnly = true)
    public Optional<PlaceOrderResult> findReplay(PlaceOrderCommand command, Instant now) {
        return idempotencyKeys.find(command.idempotencyKey(), now).map(record -> {
            if (!record.fingerprint().equals(command.fingerprint())) {
                throw new IdempotencyKeyReusedException(command.idempotencyKey());
            }
            return new PlaceOrderResult(record.orderId(), OrderStatus.PENDING, record.createdAt(), true);
        });
    }

    /** Order, idempotency key and {@code orders.created} outbox row: one atomic local transaction. */
    @Transactional
    public PlaceOrderResult create(PlaceOrderCommand command, Instant now) {
        Order order = Order.place(
                ids.next(), command.customerId(), command.productId(), command.quantity(), command.paymentType(), now);
        orders.add(order);
        idempotencyKeys.claim(new IdempotencyRecord(
                command.idempotencyKey(), command.fingerprint(), order.id(), now, now.plus(keyRetention)));
        order.pullDomainEvents().forEach(event -> outbox.record(event, null)); // caused by an HTTP request
        return new PlaceOrderResult(order.id(), order.status(), now, false);
    }
}
