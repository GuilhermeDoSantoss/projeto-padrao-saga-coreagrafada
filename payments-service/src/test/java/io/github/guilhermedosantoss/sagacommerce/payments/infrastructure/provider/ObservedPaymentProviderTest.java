package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import java.util.ArrayDeque;
import java.util.Deque;
import org.junit.jupiter.api.Test;

class ObservedPaymentProviderTest {

    private static final AuthorizationRequest REQUEST = new AuthorizationRequest(
            "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33", Money.brl(5_000), PaymentType.PIX, new CustomerId("demo-1"));

    private final TestObservationRegistry registry = TestObservationRegistry.create();
    private final Scripted delegate = new Scripted();
    private final ObservedPaymentProvider provider = new ObservedPaymentProvider(delegate, registry);

    @Test
    void anApprovalIsReturnedUnchangedAndObservedByOperationAndOutcome() {
        delegate.answers.add(new PaymentDecision.Approved("sim-1"));

        assertThat(provider.authorize(REQUEST)).isEqualTo(new PaymentDecision.Approved("sim-1"));

        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(ObservedPaymentProvider.NAME)
                .that()
                .hasContextualNameEqualTo("payment provider authorize")
                .hasLowCardinalityKeyValue("operation", "authorize")
                .hasLowCardinalityKeyValue("outcome", "APPROVED")
                .hasHighCardinalityKeyValue("payment.provider.idempotency_key", REQUEST.idempotencyKey())
                .doesNotHaveError();
    }

    @Test
    void anUncertainCallIsAnOutcomeNotAnErrorAndIsRethrownUnchanged() {
        ProviderCallException timeout = new ProviderCallException("timeout");
        delegate.answers.add(timeout);

        assertThatThrownBy(() -> provider.authorize(REQUEST)).isSameAs(timeout);

        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(ObservedPaymentProvider.NAME)
                .that()
                .hasLowCardinalityKeyValue("outcome", "UNCERTAIN")
                .doesNotHaveError();
    }

    @Test
    void aStatusQueryRecordsWhatTheProviderKnows() {
        delegate.answers.add(new ProviderStatus.Found(new PaymentDecision.Declined(DenialReason.CARD_DECLINED), 1_000));
        delegate.answers.add(new ProviderStatus.NotFound());

        assertThat(provider.status("key-1")).isInstanceOf(ProviderStatus.Found.class);
        assertThat(provider.status("key-2")).isInstanceOf(ProviderStatus.NotFound.class);

        TestObservationRegistryAssert.assertThat(registry)
                .hasNumberOfObservationsWithNameEqualTo(ObservedPaymentProvider.NAME, 2)
                .hasAnObservation(observation -> observation
                        .hasLowCardinalityKeyValue("operation", "status")
                        .hasLowCardinalityKeyValue("outcome", "FOUND_DECLINED"))
                .hasAnObservation(observation -> observation.hasLowCardinalityKeyValue("outcome", "NOT_FOUND"));
    }

    @Test
    void anUnexpectedFailureIsRecordedAsAnErrorAndRethrown() {
        IllegalStateException bug = new IllegalStateException("bug");
        delegate.answers.add(bug);

        assertThatThrownBy(() -> provider.authorize(REQUEST)).isSameAs(bug);

        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(ObservedPaymentProvider.NAME)
                .that()
                .hasLowCardinalityKeyValue("outcome", "FAILED")
                .hasError();
    }

    /** Answers (or throws) the next scripted value. */
    private static final class Scripted implements PaymentProviderPort {

        final Deque<Object> answers = new ArrayDeque<>();

        @Override
        public PaymentDecision authorize(AuthorizationRequest request) {
            return (PaymentDecision) next();
        }

        @Override
        public ProviderStatus status(String idempotencyKey) {
            return (ProviderStatus) next();
        }

        private Object next() {
            Object answer = answers.removeFirst();
            if (answer instanceof RuntimeException failure) {
                throw failure;
            }
            return answer;
        }
    }
}
