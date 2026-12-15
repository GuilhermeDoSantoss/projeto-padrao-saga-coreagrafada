package io.github.guilhermedosantoss.sagacommerce.payments.domain.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payment aggregate (blueprint §8.3, state-machines.md §3): at most one per order (INV-05).
 *
 * <pre>
 *  PENDING ──startAttempt──▶ PROCESSING ──Approved──▶ AUTHORIZED
 *                               │  ▲      ──Declined──▶ DENIED
 *                timeout/error  ▼  │ startAttempt (RECONCILE)
 *                            UNKNOWN
 * </pre>
 *
 * <ul>
 *   <li>The provider is called with {@link #providerIdempotencyKey()} = the payment id, the same key on every
 *       attempt, so the provider never charges twice (INV-05).
 *   <li>{@code UNKNOWN} is never a refusal (INV-09): it only leaves through a definitive answer of the provider.
 *   <li>A definitive decision is never overwritten by the opposite one: such a call is a bug and fails loudly.
 * </ul>
 *
 * <p>The provider is never called inside a database transaction; claiming and finishing an attempt are short
 * transactions, and {@link #attemptCount()} fences a worker whose lease expired (state-machines.md §3).
 */
public final class Payment {

    private final PaymentId id;
    private final OrderId orderId;
    private final ReservationId reservationId;
    private final CustomerId customerId;
    private final Money amount;
    private final PaymentType paymentType;
    private final UUID requestEventId;
    private final Instant createdAt;
    private PaymentStatus status;
    private DenialReason denialReason;
    private String providerReference;
    private int attemptCount;
    private Instant nextAttemptAt;
    private String lastError;
    private boolean requiresManualReview;
    private Instant updatedAt;
    private Instant finalizedAt;

    private Payment(Snapshot s) {
        this.id = Objects.requireNonNull(s.id(), "id");
        this.orderId = Objects.requireNonNull(s.orderId(), "orderId");
        this.reservationId = Objects.requireNonNull(s.reservationId(), "reservationId");
        this.customerId = Objects.requireNonNull(s.customerId(), "customerId");
        this.amount = Objects.requireNonNull(s.amount(), "amount");
        this.paymentType = Objects.requireNonNull(s.paymentType(), "paymentType");
        this.requestEventId = Objects.requireNonNull(s.requestEventId(), "requestEventId");
        this.status = Objects.requireNonNull(s.status(), "status");
        this.createdAt = Objects.requireNonNull(s.createdAt(), "createdAt");
        this.updatedAt = Objects.requireNonNull(s.updatedAt(), "updatedAt");
        this.nextAttemptAt = s.nextAttemptAt();
        this.denialReason = s.denialReason();
        this.providerReference = s.providerReference();
        this.attemptCount = s.attemptCount();
        this.lastError = s.lastError();
        this.requiresManualReview = s.requiresManualReview();
        this.finalizedAt = s.finalizedAt();
        checkInvariants();
    }

    /**
     * Payment requested by {@code inventory.reserved}: durable and {@code PENDING}, due immediately. The
     * provider is not called here (two-step processing, ADR-009).
     *
     * @param requestEventId the {@code inventory.reserved} event, causation of the events this payment emits
     */
    public static Payment request(
            PaymentId id,
            OrderId orderId,
            ReservationId reservationId,
            CustomerId customerId,
            Money amount,
            PaymentType paymentType,
            UUID requestEventId,
            Instant now) {
        return new Payment(new Snapshot(
                id,
                orderId,
                reservationId,
                customerId,
                amount,
                paymentType,
                requestEventId,
                PaymentStatus.PENDING,
                null,
                null,
                0,
                now,
                null,
                false,
                now,
                now,
                null));
    }

    public static Payment restore(Snapshot snapshot) {
        return new Payment(snapshot);
    }

    /**
     * Starts an attempt (the worker claimed the payment). A {@code PENDING} payment authorizes; an {@code UNKNOWN}
     * payment, or a {@code PROCESSING} one whose previous worker lost its lease, must reconcile first.
     *
     * @return the provider operation of this attempt
     * @throws PaymentStateException if the payment is already decided
     */
    public ProviderOperation startAttempt(Instant now) {
        ProviderOperation operation =
                switch (status) {
                    case PENDING -> ProviderOperation.AUTHORIZE;
                    case UNKNOWN, PROCESSING -> ProviderOperation.RECONCILE;
                    case AUTHORIZED, DENIED ->
                        throw new PaymentStateException("payment " + id + " is already " + status);
                };
        status = PaymentStatus.PROCESSING;
        attemptCount++;
        updatedAt = now;
        return operation;
    }

    /**
     * Applies a definitive answer of the provider.
     *
     * @return {@code APPLIED}, or {@code NO_OP} if the same decision was already recorded
     * @throws PaymentStateException if the decision contradicts the recorded one, or no attempt is running
     */
    public TransitionResult decide(PaymentDecision decision, Instant now) {
        Objects.requireNonNull(decision, "decision");
        PaymentStatus target =
                decision instanceof PaymentDecision.Approved ? PaymentStatus.AUTHORIZED : PaymentStatus.DENIED;
        if (status.isFinal()) {
            if (status != target) {
                throw new PaymentStateException("payment " + id + " is " + status + "; refusing to record " + target);
            }
            return TransitionResult.NO_OP;
        }
        if (status != PaymentStatus.PROCESSING) {
            throw new PaymentStateException("payment " + id + " has no running attempt (" + status + ")");
        }
        switch (decision) {
            case PaymentDecision.Approved approved -> providerReference = approved.providerReference();
            case PaymentDecision.Declined declined -> denialReason = declined.reason();
        }
        status = target;
        lastError = null;
        nextAttemptAt = null;
        requiresManualReview = false; // the decision resolves what the review was waiting for
        finalizedAt = now;
        updatedAt = now;
        return TransitionResult.APPLIED;
    }

    /**
     * The attempt ended without a definitive answer (timeout, provider unavailable, lost response). The payment
     * becomes {@code UNKNOWN} and will reconcile at {@code retryAt}; it is never denied for this (INV-09).
     */
    public void markUnknown(String error, Instant retryAt, Instant now) {
        if (status != PaymentStatus.PROCESSING) {
            throw new PaymentStateException("payment " + id + " has no running attempt (" + status + ")");
        }
        status = PaymentStatus.UNKNOWN;
        lastError = error;
        nextAttemptAt = Objects.requireNonNull(retryAt, "retryAt");
        updatedAt = now;
    }

    /** Flags an {@code UNKNOWN} payment for a human; it stays {@code UNKNOWN} and keeps reconciling. */
    public boolean flagForManualReview(Instant now) {
        if (status != PaymentStatus.UNKNOWN || requiresManualReview) {
            return false;
        }
        requiresManualReview = true;
        updatedAt = now;
        return true;
    }

    /** True if this payment was requested for the same reservation and amount (duplicate-request check). */
    public boolean matches(ReservationId otherReservation, Money otherAmount) {
        return reservationId.equals(otherReservation) && amount.equals(otherAmount);
    }

    /** Stable key sent to the provider on every attempt: the payment id. */
    public String providerIdempotencyKey() {
        return id.value().toString();
    }

    /**
     * Invariants of a stored payment. Breaking one means corrupted state, not bad input, so it is an {@link
     * IllegalStateException}: a consumer retries it as a technical error instead of dead-lettering the event as a
     * contract violation.
     */
    private void checkInvariants() {
        if (attemptCount < 0) {
            throw new IllegalStateException("attempt count must not be negative");
        }
        if ((status == PaymentStatus.DENIED) != (denialReason != null)) {
            throw new IllegalStateException("a denial reason is required exactly for DENIED payments");
        }
        if (status == PaymentStatus.AUTHORIZED && providerReference == null) {
            throw new IllegalStateException("an authorized payment needs the provider reference");
        }
        if (status.isFinal() != (finalizedAt != null)) {
            throw new IllegalStateException("finalizedAt is set exactly for AUTHORIZED and DENIED payments");
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(
                id,
                orderId,
                reservationId,
                customerId,
                amount,
                paymentType,
                requestEventId,
                status,
                denialReason,
                providerReference,
                attemptCount,
                nextAttemptAt,
                lastError,
                requiresManualReview,
                createdAt,
                updatedAt,
                finalizedAt);
    }

    public PaymentId id() {
        return id;
    }

    public OrderId orderId() {
        return orderId;
    }

    public ReservationId reservationId() {
        return reservationId;
    }

    public CustomerId customerId() {
        return customerId;
    }

    public Money amount() {
        return amount;
    }

    public PaymentType paymentType() {
        return paymentType;
    }

    public UUID requestEventId() {
        return requestEventId;
    }

    public PaymentStatus status() {
        return status;
    }

    public DenialReason denialReason() {
        return denialReason;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant finalizedAt() {
        return finalizedAt;
    }

    /** Complete persisted state; optional fields are {@code null} when not applicable. */
    public record Snapshot(
            PaymentId id,
            OrderId orderId,
            ReservationId reservationId,
            CustomerId customerId,
            Money amount,
            PaymentType paymentType,
            UUID requestEventId,
            PaymentStatus status,
            DenialReason denialReason,
            String providerReference,
            int attemptCount,
            Instant nextAttemptAt,
            String lastError,
            boolean requiresManualReview,
            Instant createdAt,
            Instant updatedAt,
            Instant finalizedAt) {}
}
