package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * In-process stand-in for an external payment provider (ADR-009). It is deterministic (no randomness) and keeps
 * its own durable state in {@code sim_provider_transactions}, written in <em>its own</em> transaction, as an
 * external system would: the record survives restarts, so a lost answer can be recovered with a status query.
 *
 * <p>Rules: a key already processed returns its first decision (no second charge); PIX is approved; CREDIT_CARD
 * above the limit is declined with {@code AMOUNT_LIMIT_EXCEEDED}. With {@code scenariosEnabled} (demo and test
 * profiles only, decision D11), the {@code customerId} prefix selects a scenario:
 *
 * <ul>
 *   <li>{@code sim-decline-}: declined ({@code CARD_DECLINED});
 *   <li>{@code sim-timeout-decline-}: declined, but the answer is lost (timeout on our side);
 *   <li>{@code sim-timeout-}: approved, but the answer is lost;
 *   <li>{@code sim-unavailable-}: the first calls fail <em>without</em> recording anything, then normal rules;
 *   <li>{@code sim-bug-}: approved and recorded, then the call fails with an unclassified exception (a bug or an
 *       unexpected response after the provider decided; PEND-AUD-01).
 * </ul>
 */
public final class SimulatedPaymentProvider implements PaymentProviderPort {

    static final String DECLINE = "sim-decline-";
    static final String TIMEOUT_DECLINE = "sim-timeout-decline-";
    static final String TIMEOUT = "sim-timeout-";
    static final String UNAVAILABLE = "sim-unavailable-";
    static final String BUG = "sim-bug-";

    private final JdbcClient jdbc;
    private final TransactionTemplate ownTransaction;
    private final SimulatorSettings settings;
    private final Clock clock;

    public SimulatedPaymentProvider(
            JdbcClient jdbc, PlatformTransactionManager transactionManager, SimulatorSettings settings, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public PaymentDecision authorize(AuthorizationRequest request) {
        String customer = request.customerId().value();
        String key = request.idempotencyKey();
        Optional<ProviderStatus.Found> previous = find(key);
        if (previous.isPresent()) {
            requireSameAmount(key, request.amount().amountCents());
            return previous.get().decision(); // idempotent: the same key never charges twice
        }
        if (scenario(customer, UNAVAILABLE) && registerFailure(key) <= settings.unavailableFailures()) {
            throw new ProviderCallException("simulated provider unavailable (nothing recorded)");
        }
        PaymentDecision decision = decide(request);
        PaymentDecision recorded = record(key, decision, request.amount().amountCents());
        if (scenario(customer, TIMEOUT_DECLINE) || scenario(customer, TIMEOUT)) {
            throw new ProviderCallException("simulated timeout: the provider decided, the answer was lost");
        }
        if (scenario(customer, BUG)) {
            throw new IllegalStateException("simulated unclassified failure after the provider decided");
        }
        return recorded;
    }

    @Override
    public ProviderStatus status(String idempotencyKey) {
        return find(idempotencyKey).<ProviderStatus>map(found -> found).orElseGet(ProviderStatus.NotFound::new);
    }

    private PaymentDecision decide(AuthorizationRequest request) {
        String customer = request.customerId().value();
        if (scenario(customer, DECLINE) || scenario(customer, TIMEOUT_DECLINE)) {
            return new PaymentDecision.Declined(DenialReason.CARD_DECLINED);
        }
        if (request.paymentType() == PaymentType.CREDIT_CARD
                && request.amount().amountCents() > settings.creditCardLimitCents()) {
            return new PaymentDecision.Declined(DenialReason.AMOUNT_LIMIT_EXCEEDED);
        }
        return new PaymentDecision.Approved("sim-" + request.idempotencyKey());
    }

    private boolean scenario(String customerId, String prefix) {
        return settings.scenariosEnabled() && customerId.startsWith(prefix);
    }

    private Optional<ProviderStatus.Found> find(String key) {
        return jdbc.sql("SELECT outcome, decline_reason, provider_reference, amount_cents"
                        + " FROM sim_provider_transactions WHERE idempotency_key = ?")
                .param(key)
                .query((rs, row) -> new ProviderStatus.Found(
                        "APPROVED".equals(rs.getString("outcome"))
                                ? (PaymentDecision) new PaymentDecision.Approved(rs.getString("provider_reference"))
                                : new PaymentDecision.Declined(DenialReason.valueOf(rs.getString("decline_reason"))),
                        rs.getLong("amount_cents")))
                .optional();
    }

    /** Records the decision in the simulator's own transaction; a concurrent first call for the same key wins. */
    private PaymentDecision record(String key, PaymentDecision decision, long amountCents) {
        try {
            ownTransaction.executeWithoutResult(status -> jdbc.sql("""
                            INSERT INTO sim_provider_transactions
                                (idempotency_key, outcome, decline_reason, provider_reference, amount_cents, created_at)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """)
                    .params(
                            key,
                            decision instanceof PaymentDecision.Approved ? "APPROVED" : "DECLINED",
                            decision instanceof PaymentDecision.Declined declined
                                    ? declined.reason().name()
                                    : null,
                            decision instanceof PaymentDecision.Approved approved
                                    ? approved.providerReference()
                                    : "sim-" + key,
                            amountCents,
                            LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                    .update());
            return decision;
        } catch (DuplicateKeyException concurrentFirstCall) {
            return find(key).map(ProviderStatus.Found::decision).orElseThrow(() -> concurrentFirstCall);
        }
    }

    /**
     * Like a real provider, a key replayed with another amount is refused, never answered with the first decision:
     * the caller has a bug (the payment amount is immutable), and silently approving a different charge would hide it.
     */
    private void requireSameAmount(String key, long amountCents) {
        long recorded = jdbc.sql("SELECT amount_cents FROM sim_provider_transactions WHERE idempotency_key = ?")
                .param(key)
                .query(Long.class)
                .single();
        if (recorded != amountCents) {
            throw new IllegalStateException("idempotency key " + key + " reused with amount " + amountCents
                    + " (recorded " + recorded + "); refused");
        }
    }

    private int registerFailure(String key) {
        Integer failures = ownTransaction.execute(status -> {
            jdbc.sql("""
                            INSERT INTO sim_provider_call_failures (idempotency_key, failures) VALUES (?, 1)
                            ON DUPLICATE KEY UPDATE failures = failures + 1
                            """).param(key).update();
            return jdbc.sql("SELECT failures FROM sim_provider_call_failures WHERE idempotency_key = ?")
                    .param(key)
                    .query(Integer.class)
                    .single();
        });
        return failures == null ? 0 : failures;
    }
}
