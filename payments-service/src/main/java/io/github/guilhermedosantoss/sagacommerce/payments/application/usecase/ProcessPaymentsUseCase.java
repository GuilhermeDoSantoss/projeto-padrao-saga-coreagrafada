package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentTracing;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderAnomalies;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Payment worker cycle (ADR-009 step 2, decision D12): claim, call the provider with <strong>no transaction
 * open</strong>, store the result. Not transactional itself.
 *
 * <ul>
 *   <li>{@code AUTHORIZE}: first attempt of a {@code PENDING} payment.
 *   <li>{@code RECONCILE}: an {@code UNKNOWN} payment or a crashed attempt. The provider is first asked for the
 *       status of the same key; only {@code NOT_FOUND} allows authorizing again, with the same key, so a payment
 *       is never authorized twice and a lost answer is recovered instead of guessed.
 * </ul>
 */
public final class ProcessPaymentsUseCase {

    /** Recorded when the provider call failed in an unclassified way; details are in the service log only. */
    static final String UNCLASSIFIED_PROVIDER_FAILURE = "UNCLASSIFIED_PROVIDER_FAILURE: see the service log";

    /** Recorded when the provider holds a decision for this key with another amount. */
    static final String PROVIDER_AMOUNT_MISMATCH = "PROVIDER_AMOUNT_MISMATCH: the provider recorded another amount";

    private final PaymentAttemptTransactions transactions;
    private final PaymentProviderPort provider;
    private final Clock clock;
    private final PaymentTracing tracing;
    private final ProviderAnomalies anomalies;

    public ProcessPaymentsUseCase(PaymentAttemptTransactions transactions, PaymentProviderPort provider, Clock clock) {
        this(transactions, provider, clock, PaymentTracing.NONE, ProviderAnomalies.NONE);
    }

    /**
     * @param tracing continues the trace of the payment's request around each attempt (ADR-010)
     * @param anomalies told about provider answers a person has to look at
     */
    public ProcessPaymentsUseCase(
            PaymentAttemptTransactions transactions,
            PaymentProviderPort provider,
            Clock clock,
            PaymentTracing tracing,
            ProviderAnomalies anomalies) {
        this.anomalies = Objects.requireNonNull(anomalies, "anomalies");
        this.tracing = Objects.requireNonNull(tracing, "tracing");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Runs one cycle and returns how each claimed attempt ended.
     *
     * <p>The batch shares one lease but is processed one attempt at a time: an attempt whose lease already ran out
     * is skipped without calling the provider (another worker may own it now). A failure of the provider call is an
     * outcome of that attempt ({@link #callProvider}); a failure to store the result (database) does not hold back
     * the others: that attempt keeps its claim until the lease expires and is then reconciled, and the first such
     * failure is rethrown after the batch, with the others suppressed, so it is never lost. It is wrapped in an
     * {@link AttemptsFailedException} that carries how the other attempts ended, so they are still reported.
     */
    public Map<AttemptFinish, Integer> runOnce(int batchSize, String workerId, Duration lease) {
        Map<AttemptFinish, Integer> summary = new EnumMap<>(AttemptFinish.class);
        RuntimeException failure = null; // first failure; the others are suppressed on it
        for (ClaimedAttempt attempt : transactions.claim(clock.instant(), batchSize, workerId, lease)) {
            try {
                summary.merge(process(attempt), 1, Integer::sum);
            } catch (RuntimeException ex) {
                if (failure == null) {
                    failure = ex;
                } else {
                    failure.addSuppressed(ex);
                }
            }
        }
        if (failure != null) {
            throw new AttemptsFailedException(summary, failure);
        }
        return summary;
    }

    private AttemptFinish process(ClaimedAttempt attempt) {
        Instant now = clock.instant();
        if (!now.isBefore(attempt.leaseUntil())) {
            // closes the attempt row (it would otherwise look like an attempt still running); the payment keeps
            // its claim and is reconciled by whoever claims it next
            transactions.skipExpired(attempt, now);
            return AttemptFinish.LEASE_EXPIRED;
        }
        // the provider call and the transaction that stores its result (and the outbox event) share the attempt's span
        return tracing.inAttempt(
                attempt.paymentId(),
                attempt.attemptNumber(),
                attempt.operation(),
                () -> transactions.finish(attempt, callProvider(attempt), clock.instant()));
    }

    /** Package-private for tests that simulate a crash between the provider answer and {@code finish}. */
    AttemptResult callProvider(ClaimedAttempt attempt) {
        try {
            if (attempt.operation() == ProviderOperation.RECONCILE) {
                ProviderStatus status = provider.status(attempt.request().idempotencyKey());
                if (status instanceof ProviderStatus.Found found) {
                    long requested = attempt.request().amount().amountCents();
                    if (found.amountCents() != requested) {
                        // a decision for another amount is never accepted as this payment's decision (A-F3); the
                        // amounts go to the log and the alert, not to last_error, which the API shows
                        anomalies.amountMismatch(attempt.paymentId(), requested, found.amountCents());
                        return new AttemptResult.Failed(PROVIDER_AMOUNT_MISMATCH);
                    }
                    return new AttemptResult.Decided(found.decision());
                }
            }
            return new AttemptResult.Decided(provider.authorize(attempt.request()));
        } catch (ProviderCallException uncertain) {
            return new AttemptResult.Uncertain(uncertain.getMessage());
        } catch (RuntimeException unexpected) {
            // PEND-AUD-01: the provider may have decided before failing, so this is UNKNOWN (never DENIED) and is
            // reconciled with the same key; rethrowing would keep the payment PROCESSING, re-claimed every lease.
            // a code, not the exception: last_error and error_detail are served by GET /api/v1/payments (A-F2);
            // ObservedPaymentProvider logs the stack trace
            return new AttemptResult.Failed(UNCLASSIFIED_PROVIDER_FAILURE);
        }
    }
}
