package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import java.time.Instant;
import java.util.Objects;

/**
 * The single, durable reservation decision of an order (INV-03): {@code RESERVED} or {@code REJECTED}, then
 * at most one of {@code CONFIRMED} (the pivot: the sale happened) or {@code RELEASED} (the compensation).
 *
 * <pre>
 *  RESERVED ──confirm──▶ CONFIRMED      CONFIRMED ──release──▶ ANOMALY (never released, INV-02)
 *  RESERVED ──release──▶ RELEASED       RELEASED  ──confirm──▶ ANOMALY (never confirmed, INV-02)
 *  REJECTED ──any──────▶ ReservationNotEligibleException (semantic error)
 * </pre>
 *
 * <p>An accepted reservation keeps a snapshot of the unit price and the total, which {@code
 * inventory.reserved} carries to Payments. The aggregate only changes state: the caller applies the matching
 * {@code StockLevel} movement when a transition returns {@link TransitionResult#APPLIED}.
 */
public final class StockReservation {

    private final ReservationId id;
    private final OrderId orderId;
    private final ProductId productId;
    private final int quantity;
    private final Money unitPrice;
    private final Money totalAmount;
    private final RejectionReason rejectionReason;
    private final Instant createdAt;
    private ReservationStatus status;
    private Instant updatedAt;
    private Instant confirmedAt;
    private Instant releasedAt;

    private StockReservation(
            ReservationId id,
            OrderId orderId,
            ProductId productId,
            int quantity,
            Money unitPrice,
            Money totalAmount,
            ReservationStatus status,
            RejectionReason rejectionReason,
            Instant createdAt,
            Instant updatedAt,
            Instant confirmedAt,
            Instant releasedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.orderId = Objects.requireNonNull(orderId, "orderId");
        this.productId = Objects.requireNonNull(productId, "productId");
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (quantity < 1) {
            throw new DomainValidationException("quantity must be positive");
        }
        if ((status == ReservationStatus.REJECTED) != (rejectionReason != null)) {
            throw new DomainValidationException("a rejection reason is required exactly for REJECTED decisions");
        }
        if (status != ReservationStatus.REJECTED
                && (unitPrice == null
                        || totalAmount == null
                        || !unitPrice.times(quantity).equals(totalAmount))) {
            throw new DomainValidationException("an accepted reservation needs total = unit price x quantity");
        }
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.totalAmount = totalAmount;
        this.rejectionReason = rejectionReason;
        this.confirmedAt = confirmedAt;
        this.releasedAt = releasedAt;
    }

    /** Accepted decision: snapshots the current catalog price. */
    public static StockReservation reserve(
            ReservationId id, OrderId orderId, Product product, int quantity, Instant now) {
        Money unitPrice = product.unitPrice();
        return new StockReservation(
                id,
                orderId,
                product.id(),
                quantity,
                unitPrice,
                unitPrice.times(quantity),
                ReservationStatus.RESERVED,
                null,
                now,
                now,
                null,
                null);
    }

    /** Rejected decision: durable too, so a redelivery can never turn it into a reservation (INV-03). */
    public static StockReservation reject(
            ReservationId id, OrderId orderId, ProductId productId, int quantity, RejectionReason reason, Instant now) {
        return new StockReservation(
                id,
                orderId,
                productId,
                quantity,
                null,
                null,
                ReservationStatus.REJECTED,
                Objects.requireNonNull(reason, "reason"),
                now,
                now,
                null,
                null);
    }

    /** Rebuilds a persisted reservation. */
    public static StockReservation restore(
            ReservationId id,
            OrderId orderId,
            ProductId productId,
            int quantity,
            Money unitPrice,
            Money totalAmount,
            ReservationStatus status,
            RejectionReason rejectionReason,
            Instant createdAt,
            Instant updatedAt,
            Instant confirmedAt,
            Instant releasedAt) {
        return new StockReservation(
                id,
                orderId,
                productId,
                quantity,
                unitPrice,
                totalAmount,
                status,
                rejectionReason,
                createdAt,
                updatedAt,
                confirmedAt,
                releasedAt);
    }

    /** {@code orders.confirmed}: the sale happened. */
    public TransitionResult confirm(Instant now) {
        return switch (status) {
            case RESERVED -> {
                status = ReservationStatus.CONFIRMED;
                confirmedAt = now;
                updatedAt = now;
                yield TransitionResult.APPLIED;
            }
            case CONFIRMED -> TransitionResult.NO_OP;
            case RELEASED -> TransitionResult.ANOMALY;
            case REJECTED -> throw new ReservationNotEligibleException(id, "confirm");
        };
    }

    /** {@code payments.denied}: compensation, returns the units exactly once (INV-04). */
    public TransitionResult release(Instant now) {
        return switch (status) {
            case RESERVED -> {
                status = ReservationStatus.RELEASED;
                releasedAt = now;
                updatedAt = now;
                yield TransitionResult.APPLIED;
            }
            case RELEASED -> TransitionResult.NO_OP;
            case CONFIRMED -> TransitionResult.ANOMALY;
            case REJECTED -> throw new ReservationNotEligibleException(id, "release");
        };
    }

    /** True if this decision was made for the same product and quantity. */
    public boolean matches(ProductId otherProduct, int otherQuantity) {
        return productId.equals(otherProduct) && quantity == otherQuantity;
    }

    public ReservationId id() {
        return id;
    }

    public OrderId orderId() {
        return orderId;
    }

    public ProductId productId() {
        return productId;
    }

    public int quantity() {
        return quantity;
    }

    /** Price snapshot; {@code null} for a rejected decision. */
    public Money unitPrice() {
        return unitPrice;
    }

    /** Total snapshot; {@code null} for a rejected decision. */
    public Money totalAmount() {
        return totalAmount;
    }

    public ReservationStatus status() {
        return status;
    }

    /** Reason of a rejected decision; {@code null} otherwise. */
    public RejectionReason rejectionReason() {
        return rejectionReason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant confirmedAt() {
        return confirmedAt;
    }

    public Instant releasedAt() {
        return releasedAt;
    }
}
