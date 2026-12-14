package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Order aggregate: the customer-facing state of one saga (blueprint §8.1, state-machines.md §1).
 *
 * <p>Every transition is decided here and returns a {@link TransitionResult}: repeating a transition
 * that already reached its target is a {@code NO_OP}; an event that contradicts a terminal outcome is
 * an {@code ANOMALY} and leaves the order untouched. Invariants 6, 7 and 8 are enforced by these
 * methods and, as defence in depth, by CHECK constraints in MySQL.
 */
public final class Order {

    private final OrderId id;
    private final CustomerId customerId;
    private final ProductId productId;
    private final Quantity quantity;
    private final PaymentType paymentType;
    private final Instant createdAt;
    private OrderStatus status;
    private CancellationReason cancellationReason;
    private PaymentOutcome paymentOutcome;
    private PaymentId paymentId;
    private Money totalAmount;
    private Instant stockReleasedAt;
    private Instant updatedAt;
    private Instant confirmedAt;
    private Instant cancelledAt;
    private final List<OrderDomainEvent> pendingEvents = new ArrayList<>();

    private Order(OrderSnapshot s) {
        this.id = Objects.requireNonNull(s.id(), "id");
        this.customerId = Objects.requireNonNull(s.customerId(), "customerId");
        this.productId = Objects.requireNonNull(s.productId(), "productId");
        this.quantity = Objects.requireNonNull(s.quantity(), "quantity");
        this.paymentType = Objects.requireNonNull(s.paymentType(), "paymentType");
        this.status = Objects.requireNonNull(s.status(), "status");
        this.createdAt = Objects.requireNonNull(s.createdAt(), "createdAt");
        this.updatedAt = Objects.requireNonNull(s.updatedAt(), "updatedAt");
        this.cancellationReason = s.cancellationReason();
        this.paymentOutcome = s.paymentOutcome();
        this.paymentId = s.paymentId();
        this.totalAmount = s.totalAmount();
        this.stockReleasedAt = s.stockReleasedAt();
        this.confirmedAt = s.confirmedAt();
        this.cancelledAt = s.cancelledAt();
        checkInvariants();
    }

    /** Accepts a new order in {@link OrderStatus#PENDING} and records {@link OrderPlaced}. */
    public static Order place(
            OrderId id,
            CustomerId customerId,
            ProductId productId,
            Quantity quantity,
            PaymentType paymentType,
            Instant now) {
        Order order = new Order(new OrderSnapshot(
                id,
                customerId,
                productId,
                quantity,
                paymentType,
                OrderStatus.PENDING,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                null,
                null));
        order.pendingEvents.add(new OrderPlaced(id, customerId, productId, quantity, paymentType, now));
        return order;
    }

    /** Rebuilds a stored order; rejects a snapshot that breaks an invariant. */
    public static Order restore(OrderSnapshot snapshot) {
        return new Order(snapshot);
    }

    /** {@code payments.authorized}: confirms a pending order (invariant 6). */
    public TransitionResult onPaymentAuthorized(PaymentId payment, Money total, Instant now) {
        Objects.requireNonNull(payment, "payment");
        Objects.requireNonNull(total, "total");
        if (!total.isPositive()) {
            throw new DomainValidationException("an authorized payment must have a positive total");
        }
        return switch (status) {
            case PENDING -> {
                status = OrderStatus.CONFIRMED;
                paymentOutcome = PaymentOutcome.AUTHORIZED;
                paymentId = payment;
                totalAmount = total;
                confirmedAt = now;
                updatedAt = now;
                pendingEvents.add(new OrderConfirmed(id, payment, total, now));
                yield TransitionResult.APPLIED;
            }
            case CONFIRMED -> TransitionResult.NO_OP;
            // invariant 8: a cancelled (or cancelling) order is never confirmed by a late event
            case CANCELLATION_PENDING, CANCELLED -> TransitionResult.ANOMALY;
        };
    }

    /** {@code payments.denied}: waits for the compensation; never cancels directly (invariant 7). */
    public TransitionResult onPaymentDenied(PaymentId payment, Instant now) {
        Objects.requireNonNull(payment, "payment");
        return switch (status) {
            case PENDING -> {
                status = OrderStatus.CANCELLATION_PENDING;
                paymentOutcome = PaymentOutcome.DENIED;
                paymentId = payment;
                updatedAt = now;
                yield TransitionResult.APPLIED;
            }
            case CANCELLATION_PENDING, CANCELLED -> TransitionResult.NO_OP;
            case CONFIRMED -> TransitionResult.ANOMALY;
        };
    }

    /**
     * {@code inventory.released}: durable evidence of the compensation. It may arrive before {@code
     * payments.denied} (independent consumer groups), so it also completes a {@code PENDING} order;
     * the release itself implies the payment was denied.
     */
    public TransitionResult onStockReleased(PaymentId payment, Instant releasedAt, Instant now) {
        Objects.requireNonNull(payment, "payment");
        Objects.requireNonNull(releasedAt, "releasedAt");
        return switch (status) {
            case PENDING, CANCELLATION_PENDING -> {
                status = OrderStatus.CANCELLED;
                cancellationReason = CancellationReason.PAYMENT_DENIED;
                paymentOutcome = PaymentOutcome.DENIED;
                paymentId = payment;
                stockReleasedAt = releasedAt;
                cancelledAt = now;
                updatedAt = now;
                yield TransitionResult.APPLIED;
            }
            case CANCELLED -> TransitionResult.NO_OP;
            case CONFIRMED -> TransitionResult.ANOMALY;
        };
    }

    /** {@code inventory.insufficient-stock}: no reservation exists, so no compensation is needed. */
    public TransitionResult onReservationRejected(CancellationReason reason, Instant now) {
        Objects.requireNonNull(reason, "reason");
        if (!reason.isReservationRejection()) {
            throw new DomainValidationException("a rejected reservation cannot carry reason " + reason);
        }
        return switch (status) {
            case PENDING -> {
                status = OrderStatus.CANCELLED;
                cancellationReason = reason;
                cancelledAt = now;
                updatedAt = now;
                yield TransitionResult.APPLIED;
            }
            case CANCELLED -> TransitionResult.NO_OP;
            // a denied payment implies a reservation existed: a rejection now contradicts that
            case CANCELLATION_PENDING, CONFIRMED -> TransitionResult.ANOMALY;
        };
    }

    /** Returns and clears the domain events recorded since the last call. */
    public List<OrderDomainEvent> pullDomainEvents() {
        List<OrderDomainEvent> events = List.copyOf(pendingEvents);
        pendingEvents.clear();
        return events;
    }

    public OrderSnapshot snapshot() {
        return new OrderSnapshot(
                id,
                customerId,
                productId,
                quantity,
                paymentType,
                status,
                cancellationReason,
                paymentOutcome,
                paymentId,
                totalAmount,
                stockReleasedAt,
                createdAt,
                updatedAt,
                confirmedAt,
                cancelledAt);
    }

    public OrderId id() {
        return id;
    }

    public OrderStatus status() {
        return status;
    }

    private void checkInvariants() {
        if (status == OrderStatus.CONFIRMED
                && (paymentOutcome != PaymentOutcome.AUTHORIZED || paymentId == null || totalAmount == null)) {
            throw new IllegalStateException("INV-06: order " + id + " is CONFIRMED without an authorized payment");
        }
        if (status == OrderStatus.CANCELLED && cancellationReason == null) {
            throw new IllegalStateException("order " + id + " is CANCELLED without a reason");
        }
        if (cancellationReason == CancellationReason.PAYMENT_DENIED && stockReleasedAt == null) {
            throw new IllegalStateException("INV-07: order " + id + " cancelled by PAYMENT_DENIED without a release");
        }
    }
}
