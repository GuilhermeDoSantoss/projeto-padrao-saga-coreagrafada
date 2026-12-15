package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.AttemptFinish;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ProcessPaymentsUseCase;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * The worker drains a backlog: a full batch is followed at once by another one, up to the configured cap (final review
 * benchmark: one batch per second capped the saga at 10 payments/s and a backlog grew under 20 orders/s).
 */
class PaymentWorkerTest {

    private final ProcessPaymentsUseCase useCase = mock(ProcessPaymentsUseCase.class);

    @Test
    void aFullBatchIsFollowedAtOnceUntilABatchIsNotFull() {
        when(useCase.runOnce(anyInt(), anyString(), any(Duration.class)))
                .thenReturn(Map.of(AttemptFinish.AUTHORIZED, 10))
                .thenReturn(Map.of(AttemptFinish.AUTHORIZED, 7, AttemptFinish.DENIED, 3))
                .thenReturn(Map.of(AttemptFinish.DENIED, 4));

        worker(Map.of()).poll();

        verify(useCase, times(3)).runOnce(anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void anEmptyOrPartialBatchEndsThePoll() {
        when(useCase.runOnce(anyInt(), anyString(), any(Duration.class))).thenReturn(Map.of());

        worker(Map.of()).poll();

        verify(useCase, times(1)).runOnce(anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void aPollNeverRunsMoreBatchesThanTheCap() {
        when(useCase.runOnce(anyInt(), anyString(), any(Duration.class)))
                .thenReturn(Map.of(AttemptFinish.AUTHORIZED, 10));

        worker(Map.of("saga.payments.worker.max-batches-per-poll", "4")).poll();

        verify(useCase, times(4)).runOnce(anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void aFailedBatchEndsThePollUntilTheNextOne() {
        when(useCase.runOnce(anyInt(), anyString(), any(Duration.class)))
                .thenReturn(Map.of(AttemptFinish.AUTHORIZED, 10))
                .thenThrow(new IllegalStateException("database down"));

        worker(Map.of()).poll();

        verify(useCase, times(2)).runOnce(anyInt(), anyString(), any(Duration.class));
    }

    private PaymentWorker worker(Map<String, String> overrides) {
        PaymentsProperties properties = new Binder(new MapConfigurationPropertySource(overrides))
                .bindOrCreate("saga.payments", PaymentsProperties.class);
        return new PaymentWorker(useCase, properties, new SimpleMeterRegistry());
    }
}
