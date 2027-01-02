package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAlreadyRequestedException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAttemptLog;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentRepository;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** In-memory ports for use-case tests; locking, fencing in SQL and transactions are covered by the ITs. */
final class InMemoryPayments
        implements ProcessedEvents, PaymentRepository, PaymentAttemptLog, PaymentEventOutbox, PaymentProviderPort {

    final Map<String, String> inbox = new HashMap<>();
    final Map<PaymentId, Payment> payments = new LinkedHashMap<>();
    final Map<PaymentId, Instant> leases = new HashMap<>();
    final List<String> attemptLog = new ArrayList<>();
    final List<String> events = new ArrayList<>();
    final List<String> providerCalls = new ArrayList<>();
    final Map<String, PaymentDecision> providerRecords = new HashMap<>();
    /** Amount the provider recorded per key; a key recorded without one is taken to have the default amount. */
    final Map<String, Long> providerAmounts = new HashMap<>();

    static final long DEFAULT_AMOUNT = 1_000;
    final Deque<Object> scriptedAuthorize = new ArrayDeque<>();
    /** Payments whose result cannot be stored (simulates a database failure inside {@code finish}). */
    final Set<PaymentId> failingSaves = new HashSet<>();
    /** Idempotency keys whose status query fails as unavailable (no answer). */
    final Set<String> unavailableFor = new HashSet<>();
    /** Idempotency keys whose status query fails in an unexpected way (a defect, not a timeout). */
    final Set<String> brokenFor = new HashSet<>();
    /** Runs on every status query, e.g. to make the provider slow. */
    Runnable onStatus = () -> {};

    @Override
    public void register(EventReceipt receipt, OrderId orderId) {
        if (inbox.putIfAbsent(receipt.consumer() + "/" + receipt.eventId(), "APPLIED") != null) {
            throw new DuplicateEventException(receipt.consumer(), receipt.eventId(), null);
        }
    }

    @Override
    public void recordOutcome(EventReceipt receipt, String outcome) {
        inbox.put(receipt.consumer() + "/" + receipt.eventId(), outcome);
    }

    @Override
    public void add(Payment payment) {
        if (payments.values().stream().anyMatch(p -> p.orderId().equals(payment.orderId()))) {
            throw new PaymentAlreadyRequestedException(payment.orderId(), null);
        }
        payments.put(payment.id(), copy(payment));
    }

    @Override
    public Optional<Payment> findByOrderId(OrderId orderId) {
        return payments.values().stream()
                .filter(p -> p.orderId().equals(orderId))
                .findFirst()
                .map(InMemoryPayments::copy);
    }

    @Override
    public Optional<Payment> lockById(PaymentId id) {
        return Optional.ofNullable(payments.get(id)).map(InMemoryPayments::copy);
    }

    @Override
    public List<Payment> lockClaimable(Instant now, int limit) {
        return payments.values().stream()
                .filter(p -> switch (p.status()) {
                    case PENDING, UNKNOWN -> !p.snapshot().nextAttemptAt().isAfter(now);
                    case PROCESSING -> leases.get(p.id()).isBefore(now);
                    default -> false;
                })
                .limit(limit)
                .map(InMemoryPayments::copy)
                .toList();
    }

    @Override
    public void saveClaim(Payment payment, String leaseOwner, Instant leaseUntil) {
        payments.put(payment.id(), copy(payment));
        leases.put(payment.id(), leaseUntil);
    }

    @Override
    public void saveResult(Payment payment) {
        if (failingSaves.contains(payment.id())) {
            throw new IllegalStateException("database unavailable while storing the result");
        }
        payments.put(payment.id(), copy(payment));
        leases.remove(payment.id());
    }

    @Override
    public void started(PaymentId paymentId, int attemptNumber, ProviderOperation operation, Instant startedAt) {
        attemptLog.add(attemptNumber + ":" + operation);
    }

    @Override
    public void finished(PaymentId paymentId, int attemptNumber, String result, String detail, Instant finishedAt) {
        attemptLog.add(attemptNumber + ":" + result);
    }

    @Override
    public void authorized(Payment payment) {
        events.add("payments.authorized:" + payment.orderId());
    }

    @Override
    public void denied(Payment payment) {
        events.add("payments.denied:" + payment.orderId());
    }

    /** Scripted provider: each authorize call consumes the next scripted answer (a decision or an exception). */
    @Override
    public PaymentDecision authorize(AuthorizationRequest request) {
        providerCalls.add("authorize:" + request.idempotencyKey());
        PaymentDecision recorded = providerRecords.get(request.idempotencyKey());
        if (recorded != null) {
            return recorded;
        }
        Object next = scriptedAuthorize.isEmpty() ? new PaymentDecision.Approved("sim-ok") : scriptedAuthorize.poll();
        if (next instanceof LostResponse lost) {
            providerRecords.put(request.idempotencyKey(), lost.decision());
            providerAmounts.put(request.idempotencyKey(), request.amount().amountCents());
            throw new ProviderCallException("timeout after the provider decided");
        }
        if (next instanceof FailedAfterDeciding failed) {
            providerRecords.put(request.idempotencyKey(), failed.decision());
            providerAmounts.put(request.idempotencyKey(), request.amount().amountCents());
            throw new IllegalStateException("unexpected response format after the provider decided");
        }
        if (next instanceof RuntimeException failure) {
            throw failure;
        }
        PaymentDecision decision = (PaymentDecision) next;
        providerRecords.put(request.idempotencyKey(), decision);
        providerAmounts.put(request.idempotencyKey(), request.amount().amountCents());
        return decision;
    }

    @Override
    public ProviderStatus status(String idempotencyKey) {
        providerCalls.add("status:" + idempotencyKey);
        onStatus.run();
        if (unavailableFor.contains(idempotencyKey)) {
            throw new ProviderCallException("provider unavailable");
        }
        if (brokenFor.contains(idempotencyKey)) {
            throw new IllegalStateException("unreadable provider answer");
        }
        PaymentDecision recorded = providerRecords.get(idempotencyKey);
        return recorded == null
                ? new ProviderStatus.NotFound()
                : new ProviderStatus.Found(recorded, providerAmounts.getOrDefault(idempotencyKey, DEFAULT_AMOUNT));
    }

    Payment payment(PaymentId id) {
        return payments.get(id);
    }

    PaymentStatus status(PaymentId id) {
        return payments.get(id).status();
    }

    /** The provider decides, then the answer is lost (timeout on our side). */
    record LostResponse(PaymentDecision decision) {}

    /** The provider decides, then the adapter fails in an unclassified way (a bug, an unexpected response). */
    record FailedAfterDeciding(PaymentDecision decision) {}

    private static Payment copy(Payment payment) {
        return Payment.restore(payment.snapshot());
    }
}
