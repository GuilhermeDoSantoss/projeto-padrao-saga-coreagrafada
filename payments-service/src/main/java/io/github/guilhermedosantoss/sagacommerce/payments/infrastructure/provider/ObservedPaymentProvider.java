package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderCallException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProviderStatus;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Observes every call to the payment provider (ADR-010): a {@code payment.provider} span, child of the payment attempt,
 * and a timer with a percentile histogram tagged by {@code operation} ({@code authorize}, {@code status}) and {@code
 * outcome} ({@code APPROVED}, {@code DECLINED}, {@code FOUND_*}, {@code NOT_FOUND}, {@code UNCERTAIN}). An uncertain
 * call (timeout, unavailable) is an outcome, not an error: it is the {@code UNKNOWN} path of ADR-009. The delegate's
 * behaviour is unchanged; the idempotency key is recorded on the span only.
 */
public final class ObservedPaymentProvider implements PaymentProviderPort {

    static final String NAME = "payment.provider";

    private static final Logger log = LoggerFactory.getLogger(ObservedPaymentProvider.class);

    private final PaymentProviderPort delegate;
    private final ObservationRegistry registry;

    public ObservedPaymentProvider(PaymentProviderPort delegate, ObservationRegistry registry) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public PaymentDecision authorize(AuthorizationRequest request) {
        return observe(
                "authorize",
                request.idempotencyKey(),
                () -> delegate.authorize(request),
                ObservedPaymentProvider::name);
    }

    @Override
    public ProviderStatus status(String idempotencyKey) {
        return observe("status", idempotencyKey, () -> delegate.status(idempotencyKey), status -> switch (status) {
            case ProviderStatus.Found found -> "FOUND_" + name(found.decision());
            case ProviderStatus.NotFound notFound -> "NOT_FOUND";
        });
    }

    private <T> T observe(String operation, String key, Supplier<T> call, Function<T, String> outcome) {
        Observation observation = Observation.createNotStarted(NAME, registry)
                .contextualName("payment provider " + operation)
                .lowCardinalityKeyValue("operation", operation)
                .highCardinalityKeyValue("payment.provider.idempotency_key", key)
                .start();
        T result;
        try (Observation.Scope scope = observation.openScope()) {
            result = call.get();
        } catch (ProviderCallException uncertain) {
            safely(() -> observation.lowCardinalityKeyValue("outcome", "UNCERTAIN"));
            safely(observation::stop);
            throw uncertain;
        } catch (RuntimeException ex) {
            // the only place with the stack trace: the worker records the attempt as UNKNOWN for manual review
            log.error(
                    "Unexpected failure of the payment provider ({} {}); the outcome is unknown and is reconciled "
                            + "with the same key",
                    operation,
                    key,
                    ex);
            safely(() -> {
                observation.lowCardinalityKeyValue("outcome", "FAILED");
                observation.error(ex);
            });
            safely(observation::stop);
            throw ex;
        }
        // the provider already answered: a telemetry problem must not turn a decision into an error
        safely(() -> observation.lowCardinalityKeyValue("outcome", outcome.apply(result)));
        safely(observation::stop);
        return result;
    }

    private static void safely(Runnable telemetry) {
        try {
            telemetry.run();
        } catch (RuntimeException ex) {
            log.debug("Provider observation bookkeeping failed; the answer is unaffected", ex);
        }
    }

    private static String name(PaymentDecision decision) {
        return switch (decision) {
            case PaymentDecision.Approved approved -> "APPROVED";
            case PaymentDecision.Declined declined -> "DECLINED";
        };
    }
}
