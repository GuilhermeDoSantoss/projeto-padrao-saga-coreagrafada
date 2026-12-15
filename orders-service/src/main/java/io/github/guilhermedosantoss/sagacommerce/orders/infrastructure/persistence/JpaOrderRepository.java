package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.persistence;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CancellationReason;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Money;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderSnapshot;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentOutcome;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * {@link OrderRepository} on JPA/MySQL. {@code persist} (not {@code merge}) is used for inserts: the id
 * is assigned by the application, so {@code merge} would issue a useless SELECT first. Updates go through the
 * managed entity read by {@link #lockById} ({@code SELECT ... FOR UPDATE}); the row lock, not an optimistic
 * version, serializes the saga events of one order, so a concurrent event waits instead of failing.
 */
@Repository
class JpaOrderRepository implements OrderRepository {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void add(Order order) {
        entityManager.persist(toEntity(order.snapshot()));
        entityManager.flush(); // the idempotency key row references this order (FK) in the same transaction
    }

    @Override
    public Optional<Order> findById(OrderId id) {
        return Optional.ofNullable(entityManager.find(OrderEntity.class, id.value()))
                .map(JpaOrderRepository::toDomain);
    }

    @Override
    public Optional<Order> lockById(OrderId id) {
        return Optional.ofNullable(entityManager.find(OrderEntity.class, id.value(), LockModeType.PESSIMISTIC_WRITE))
                .map(JpaOrderRepository::toDomain);
    }

    @Override
    public void update(Order order) {
        OrderSnapshot s = order.snapshot();
        OrderEntity managed = entityManager.find(OrderEntity.class, s.id().value());
        if (managed == null || entityManager.getLockMode(managed) != LockModeType.PESSIMISTIC_WRITE) {
            throw new IllegalStateException("order " + s.id() + " must be locked in this transaction before update");
        }
        copyTransitionState(s, managed);
        entityManager.flush(); // CHECK constraints fail here, inside the consumer transaction, not at commit
    }

    private static OrderEntity toEntity(OrderSnapshot s) {
        OrderEntity e = new OrderEntity();
        e.id = s.id().value();
        e.customerId = s.customerId().value();
        e.productId = s.productId().value();
        e.quantity = s.quantity().value();
        e.paymentType = s.paymentType().name();
        e.createdAt = s.createdAt();
        e.stalledSince = s.stalledSince();
        copyTransitionState(s, e);
        return e;
    }

    /**
     * Columns a transition may change. Identity, creation time and {@code stalled_since} (owned by the local
     * reconciliation, PEND-F2-08) are never copied back, so an update cannot erase them.
     */
    private static void copyTransitionState(OrderSnapshot s, OrderEntity e) {
        e.status = s.status().name();
        e.cancellationReason =
                s.cancellationReason() == null ? null : s.cancellationReason().name();
        e.paymentOutcome =
                s.paymentOutcome() == null ? null : s.paymentOutcome().name();
        e.paymentId = s.paymentId() == null ? null : s.paymentId().value();
        e.reservationId = s.reservationId() == null ? null : s.reservationId().value();
        e.totalAmountCents = s.totalAmount() == null ? null : s.totalAmount().amountCents();
        e.currency = s.totalAmount() == null ? null : s.totalAmount().currency().getCurrencyCode();
        e.stockReleasedAt = s.stockReleasedAt();
        e.updatedAt = s.updatedAt();
        e.confirmedAt = s.confirmedAt();
        e.cancelledAt = s.cancelledAt();
    }

    private static Order toDomain(OrderEntity e) {
        return Order.restore(new OrderSnapshot(
                new OrderId(e.id),
                new CustomerId(e.customerId),
                new ProductId(e.productId),
                new Quantity(e.quantity),
                PaymentType.valueOf(e.paymentType),
                OrderStatus.valueOf(e.status),
                e.cancellationReason == null ? null : CancellationReason.valueOf(e.cancellationReason),
                e.paymentOutcome == null ? null : PaymentOutcome.valueOf(e.paymentOutcome),
                e.paymentId == null ? null : new PaymentId(e.paymentId),
                e.reservationId == null ? null : new ReservationId(e.reservationId),
                e.totalAmountCents == null ? null : Money.of(e.totalAmountCents, e.currency),
                e.stockReleasedAt,
                e.stalledSince,
                e.createdAt,
                e.updatedAt,
                e.confirmedAt,
                e.cancelledAt));
    }
}
