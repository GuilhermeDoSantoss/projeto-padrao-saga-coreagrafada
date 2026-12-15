package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * JPA mapping of {@code orders}. A plain data carrier: enums are stored as strings and every rule
 * lives in the domain {@code Order}; {@link JpaOrderRepository} converts between the two.
 */
@Entity
@Table(name = "orders")
class OrderEntity {

    @Id
    @Column(name = "id", columnDefinition = "binary(16)")
    UUID id;

    @Column(name = "customer_id", nullable = false, length = 64)
    String customerId;

    @Column(name = "product_id", nullable = false, columnDefinition = "binary(16)")
    UUID productId;

    @Column(name = "quantity", nullable = false)
    int quantity;

    @Column(name = "payment_type", nullable = false, length = 20)
    String paymentType;

    @Column(name = "status", nullable = false, length = 30)
    String status;

    @Column(name = "cancellation_reason", length = 40)
    String cancellationReason;

    @Column(name = "payment_outcome", length = 20)
    String paymentOutcome;

    @Column(name = "payment_id", columnDefinition = "binary(16)")
    UUID paymentId;

    @Column(name = "reservation_id", columnDefinition = "binary(16)")
    UUID reservationId;

    @Column(name = "total_amount_cents")
    Long totalAmountCents;

    @Column(name = "currency", columnDefinition = "char(3)")
    String currency;

    @Column(name = "stock_released_at")
    Instant stockReleasedAt;

    /** Owned by the local reconciliation (Phase 5): written on insert, never by an order update (PEND-F2-08). */
    @Column(name = "stalled_since", updatable = false)
    Instant stalledSince;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    Instant updatedAt;

    @Column(name = "confirmed_at")
    Instant confirmedAt;

    @Column(name = "cancelled_at")
    Instant cancelledAt;

    protected OrderEntity() {
        // JPA
    }
}
