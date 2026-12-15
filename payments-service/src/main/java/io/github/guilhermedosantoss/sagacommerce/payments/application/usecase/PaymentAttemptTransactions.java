package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAttemptLog;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentRepository;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.TransitionResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two short transactions around a provider call (ADR-009). Kept in their own bean so each one commits before
 * the provider is called: {@link #claim} ends before the network call, {@link #finish} starts after it.
 */
public class PaymentAttemptTransactions {

    private final PaymentRepository payments;
    private final PaymentAttemptLog attempts;
    private final PaymentEventOutbox outbox;
    private final UnknownRetryPolicy retryPolicy;

    public PaymentAttemptTransactions(
            PaymentRepository payments,
            PaymentAttemptLog attempts,
            PaymentEventOutbox outbox,
            UnknownRetryPolicy retryPolicy) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.attempts = Objects.requireNonNull(attempts, "attempts");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
    }

    /**
     * Claims due payments ({@code FOR UPDATE SKIP LOCKED}, so two workers never claim the same one), starts an
     * attempt on each and records it, then commits. The lease lets another worker take over after a crash.
     */
    @Transactional
    public List<ClaimedAttempt> claim(Instant now, int limit, String workerId, Duration lease) {
        List<ClaimedAttempt> claimed = new ArrayList<>();
        for (Payment payment : payments.lockClaimable(now, limit)) {
            ProviderOperation operation = payment.startAttempt(now);
            payments.saveClaim(payment, workerId, now.plus(lease));
            attempts.started(payment.id(), payment.attemptCount(), operation, now);
            claimed.add(new ClaimedAttempt(
                    payment.id(),
                    payment.attemptCount(),
                    operation,
                    new AuthorizationRequest(
                            payment.providerIdempotencyKey(),
                            payment.amount(),
                            payment.paymentType(),
                            payment.customerId()),
                    now.plus(lease)));
        }
        return claimed;
    }

    /**
     * Stores the result of an attempt, fenced by the attempt number: if another worker claimed the payment in the
     * meantime, this result is discarded (that worker reconciles with the same idempotency key and reaches the
     * same decision). A decision and its outbox event are written in the same transaction.
     */
    @Transactional
    public AttemptFinish finish(ClaimedAttempt attempt, AttemptResult result, Instant now) {
        Optional<Payment> locked = payments.lockById(attempt.paymentId());
        if (locked.isEmpty()
                || locked.get().status() != PaymentStatus.PROCESSING
                || locked.get().attemptCount() != attempt.attemptNumber()) {
            AttemptFinish fenced = locked.isPresent() && contradicts(locked.get(), result)
                    ? AttemptFinish.CONTRADICTED
                    : AttemptFinish.FENCED;
            attempts.finished(attempt.paymentId(), attempt.attemptNumber(), "FENCED", describe(result), now);
            return fenced;
        }
        Payment payment = locked.get();
        AttemptFinish finish =
                switch (result) {
                    case AttemptResult.Decided decided -> decide(payment, decided.decision(), now);
                    case AttemptResult.Uncertain uncertain -> unknown(payment, uncertain.error(), false, now);
                    case AttemptResult.Failed failed -> unknown(payment, failed.error(), true, now);
                };
        payments.saveResult(payment);
        attempts.finished(payment.id(), attempt.attemptNumber(), finish.name(), describe(result), now);
        return finish;
    }

    /**
     * Records that an attempt was abandoned because its lease ran out before the provider was called: {@code FENCED}
     * (the schema's value for an attempt whose result does not count), with the reason in the detail. Only the attempt
     * row changes, and only if it has no result yet; the payment is left to whoever claims it next.
     */
    @Transactional
    public void skipExpired(ClaimedAttempt attempt, Instant now) {
        attempts.finished(
                attempt.paymentId(),
                attempt.attemptNumber(),
                "FENCED",
                "lease ran out before the provider call; not sent",
                now);
    }

    /** No reliable answer: reconcile later with the same key, and ask a human when the policy (or the error) says so. */
    private AttemptFinish unknown(Payment payment, String error, boolean unclassified, Instant now) {
        Instant retryAt = now.plus(retryPolicy.delayAfter(payment.attemptCount()));
        payment.markUnknown(error, retryAt, now);
        if (unclassified || retryPolicy.needsManualReview(payment.createdAt(), now)) {
            payment.flagForManualReview(now);
        }
        return AttemptFinish.UNKNOWN;
    }

    private AttemptFinish decide(Payment payment, PaymentDecision decision, Instant now) {
        if (payment.decide(decision, now) == TransitionResult.APPLIED) {
            if (payment.status() == PaymentStatus.AUTHORIZED) {
                outbox.authorized(payment);
            } else {
                outbox.denied(payment);
            }
        }
        return payment.status() == PaymentStatus.AUTHORIZED ? AttemptFinish.AUTHORIZED : AttemptFinish.DENIED;
    }

    /** A stale decision that disagrees with the final one: impossible with an idempotent provider, so reported. */
    private static boolean contradicts(Payment payment, AttemptResult result) {
        if (!(result instanceof AttemptResult.Decided decided)
                || !payment.status().isFinal()) {
            return false;
        }
        PaymentStatus reported = decided.decision() instanceof PaymentDecision.Approved
                ? PaymentStatus.AUTHORIZED
                : PaymentStatus.DENIED;
        return reported != payment.status();
    }

    private static String describe(AttemptResult result) {
        return switch (result) {
            case AttemptResult.Decided decided ->
                switch (decided.decision()) {
                    case PaymentDecision.Approved approved -> "reference " + approved.providerReference();
                    case PaymentDecision.Declined declined -> declined.reason().name();
                };
            case AttemptResult.Uncertain uncertain -> uncertain.error();
            case AttemptResult.Failed failed -> "UNEXPECTED " + failed.error();
        };
    }
}
