package io.github.guilhermedosantoss.sagacommerce.payments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStateException;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.TransitionResult;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");
    private static final Instant T1 = T0.plusSeconds(1);

    @Test
    void aRequestedPaymentIsPendingAndUsesItsIdAsTheProviderKey() {
        Payment payment = payment();

        assertThat(payment.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payment.attemptCount()).isZero();
        assertThat(payment.providerIdempotencyKey())
                .isEqualTo(payment.id().value().toString());
    }

    @Test
    void theFirstAttemptAuthorizesAndAnApprovalIsFinal() {
        Payment payment = payment();

        assertThat(payment.startAttempt(T1)).isEqualTo(ProviderOperation.AUTHORIZE);
        assertThat(payment.decide(new PaymentDecision.Approved("sim-1"), T1)).isEqualTo(TransitionResult.APPLIED);
        assertThat(payment.status()).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(payment.finalizedAt()).isEqualTo(T1);
        assertThat(payment.decide(new PaymentDecision.Approved("sim-1"), T1)).isEqualTo(TransitionResult.NO_OP);
    }

    @Test
    void aDeclineIsFinalWithItsReason() {
        Payment payment = payment();
        payment.startAttempt(T1);

        payment.decide(new PaymentDecision.Declined(DenialReason.CARD_DECLINED), T1);

        assertThat(payment.status()).isEqualTo(PaymentStatus.DENIED);
        assertThat(payment.denialReason()).isEqualTo(DenialReason.CARD_DECLINED);
    }

    @Test
    void aDefinitiveDecisionIsNeverOverwrittenByTheOpposite() {
        Payment authorized = payment();
        authorized.startAttempt(T1);
        authorized.decide(new PaymentDecision.Approved("sim-1"), T1);
        Payment denied = payment();
        denied.startAttempt(T1);
        denied.decide(new PaymentDecision.Declined(DenialReason.CARD_DECLINED), T1);

        assertThatThrownBy(() -> authorized.decide(new PaymentDecision.Declined(DenialReason.CARD_DECLINED), T1))
                .isInstanceOf(PaymentStateException.class);
        assertThatThrownBy(() -> denied.decide(new PaymentDecision.Approved("sim-2"), T1))
                .isInstanceOf(PaymentStateException.class);
        assertThatThrownBy(() -> authorized.startAttempt(T1)).isInstanceOf(PaymentStateException.class);
    }

    @Test
    void aTimeoutIsUnknownNotDeniedAndTheNextAttemptReconciles() {
        Payment payment = payment();
        payment.startAttempt(T1);

        payment.markUnknown("timeout", T1.plusSeconds(5), T1);

        assertThat(payment.status()).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(payment.denialReason()).isNull();
        assertThat(payment.startAttempt(T1.plusSeconds(5))).isEqualTo(ProviderOperation.RECONCILE);
        assertThat(payment.attemptCount()).isEqualTo(2);
        payment.decide(new PaymentDecision.Approved("sim-1"), T1.plusSeconds(6));
        assertThat(payment.status()).isEqualTo(PaymentStatus.AUTHORIZED);
    }

    @Test
    void aCrashedAttemptIsReconciledNotAuthorizedAgain() {
        Payment payment = payment();
        payment.startAttempt(T1); // the worker crashed while PROCESSING

        assertThat(payment.startAttempt(T1.plusSeconds(60))).isEqualTo(ProviderOperation.RECONCILE);
    }

    @Test
    void decisionsNeedARunningAttempt() {
        Payment payment = payment();

        assertThatThrownBy(() -> payment.decide(new PaymentDecision.Approved("x"), T1))
                .isInstanceOf(PaymentStateException.class);
        assertThatThrownBy(() -> payment.markUnknown("x", T1, T1)).isInstanceOf(PaymentStateException.class);
    }

    @Test
    void onlyUnknownPaymentsAreFlaggedForManualReview() {
        Payment payment = payment();
        assertThat(payment.flagForManualReview(T1)).isFalse();
        payment.startAttempt(T1);
        payment.markUnknown("timeout", T1, T1);

        assertThat(payment.flagForManualReview(T1)).isTrue();
        assertThat(payment.flagForManualReview(T1)).isFalse();
        assertThat(payment.status()).isEqualTo(PaymentStatus.UNKNOWN);

        payment.startAttempt(T1);
        payment.decide(new PaymentDecision.Approved("sim-ref"), T1);
        assertThat(payment.snapshot().requiresManualReview())
                .as("the decision resolves what the review was waiting for")
                .isFalse();
    }

    @Test
    void amountsArePositiveBrlCents() {
        assertThatThrownBy(() -> Money.brl(0)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> new Money(100, Currency.getInstance("USD")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> new CustomerId("x")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void restoreRejectsInconsistentSnapshots() {
        Payment.Snapshot denied = payment().snapshot();
        var noReason = new Payment.Snapshot(
                denied.id(),
                denied.orderId(),
                denied.reservationId(),
                denied.customerId(),
                denied.amount(),
                denied.paymentType(),
                denied.requestEventId(),
                PaymentStatus.DENIED,
                null,
                null,
                1,
                null,
                null,
                false,
                T0,
                T0,
                T0);
        var authorizedWithoutReference = new Payment.Snapshot(
                denied.id(),
                denied.orderId(),
                denied.reservationId(),
                denied.customerId(),
                denied.amount(),
                denied.paymentType(),
                denied.requestEventId(),
                PaymentStatus.AUTHORIZED,
                null,
                null,
                1,
                null,
                null,
                false,
                T0,
                T0,
                T0);

        assertThatThrownBy(() -> Payment.restore(noReason)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> Payment.restore(authorizedWithoutReference))
                .as("corrupted state, retried as a technical error, never dead-lettered as a contract error")
                .isInstanceOf(IllegalStateException.class)
                .isNotInstanceOf(DomainValidationException.class);
    }

    static Payment payment() {
        return Payment.request(
                new PaymentId(UUID.randomUUID()),
                new OrderId(UUID.randomUUID()),
                new ReservationId(UUID.randomUUID()),
                new CustomerId("demo-customer-001"),
                Money.brl(25_980),
                PaymentType.PIX,
                UUID.randomUUID(),
                T0);
    }

    /**
     * A reference that {@code provider_reference} cannot store is refused where the answer is read, so the attempt ends
     * UNKNOWN for manual review. Accepted here, it would fail on every save and the payment would never leave PROCESSING.
     */
    @Test
    void aProviderReferenceThatCannotBeStoredIsNotADecision() {
        String longest = "r".repeat(PaymentDecision.Approved.MAX_REFERENCE_LENGTH);

        assertThat(new PaymentDecision.Approved(longest).providerReference()).isEqualTo(longest);
        assertThatThrownBy(() -> new PaymentDecision.Approved(longest + "r"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentDecision.Approved(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
