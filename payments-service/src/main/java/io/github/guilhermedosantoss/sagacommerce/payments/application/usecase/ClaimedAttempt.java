package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.AuthorizationRequest;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ProviderOperation;
import java.time.Instant;
import java.util.Objects;

/**
 * An attempt claimed by this worker: what to ask the provider, and the attempt number that fences the result
 * (a worker whose lease expired cannot overwrite the attempt of the next one).
 */
public record ClaimedAttempt(
        PaymentId paymentId,
        int attemptNumber,
        ProviderOperation operation,
        AuthorizationRequest request,
        Instant leaseUntil) {

    public ClaimedAttempt {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(leaseUntil, "leaseUntil");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(request, "request");
    }
}
