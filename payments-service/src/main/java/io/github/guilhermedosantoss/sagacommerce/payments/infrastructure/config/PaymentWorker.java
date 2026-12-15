package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.AttemptFinish;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.AttemptsFailedException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ProcessPaymentsUseCase;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the payment worker every {@code poll-interval} (decision D12). An operational failure (database down) is
 * logged and the next cycle retries: nothing is lost, the payments stay claimable. JVM errors are not caught.
 */
@Component
@ConditionalOnProperty(prefix = "saga.payments.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
class PaymentWorker {

    private static final Logger log = LoggerFactory.getLogger(PaymentWorker.class);

    private final ProcessPaymentsUseCase processPayments;
    private final PaymentsProperties.Worker settings;
    private final MeterRegistry meters;
    private final String workerId =
            "payments-worker-" + UUID.randomUUID().toString().substring(0, 8);

    PaymentWorker(ProcessPaymentsUseCase processPayments, PaymentsProperties properties, MeterRegistry meters) {
        this.processPayments = processPayments;
        this.settings = properties.worker();
        this.meters = meters;
    }

    @Scheduled(
            initialDelayString = "${saga.payments.worker.poll-interval:1s}",
            fixedDelayString = "${saga.payments.worker.poll-interval:1s}")
    void poll() {
        // A full batch is followed at once by another one, as the outbox relay does: with one batch per poll the
        // worker capped the saga at batch-size payments per second and a backlog grew under 20 orders/s (final
        // review benchmark). The cap bounds how long one poll holds a thread of the shared scheduler; a payment
        // UNKNOWN or deferred is not due again at once, so the loop never hammers a provider that is down.
        for (int batch = 0; batch < settings.maxBatchesPerPoll(); batch++) {
            if (cycle() < settings.batchSize()) {
                return;
            }
        }
    }

    /** One batch; returns how many attempts it finished (0 after a failure, so the poll stops). */
    int cycle() {
        try {
            Map<AttemptFinish, Integer> summary =
                    processPayments.runOnce(settings.batchSize(), workerId, settings.lease());
            if (!summary.isEmpty()) {
                log.info("Payment worker {} cycle: {}", workerId, summary);
            }
            report(summary);
            return summary.values().stream().mapToInt(Integer::intValue).sum();
        } catch (AttemptsFailedException ex) {
            // the attempts that did finish are still reported: an anomaly in the same batch must not be lost
            report(ex.completed());
            log.warn(
                    "Payment worker cycle stored {} but a result could not be stored; that attempt keeps its claim "
                            + "until the lease expires and is then reconciled",
                    ex.completed(),
                    ex.getCause());
            return 0;
        } catch (RuntimeException ex) {
            log.warn("Payment worker cycle failed before any attempt; retrying on the next cycle", ex);
            return 0;
        }
    }

    private void report(Map<AttemptFinish, Integer> summary) {
        // bounded tag: one of the AttemptFinish values (AUTHORIZED, DENIED, UNKNOWN, FENCED, ...)
        summary.forEach((finish, count) -> meters.counter("saga.payments.attempts", "outcome", finish.name())
                .increment(count));
        int contradicted = summary.getOrDefault(AttemptFinish.CONTRADICTED, 0);
        if (contradicted > 0) {
            meters.counter("saga.anomalies", "consumer", "payments-service.worker")
                    .increment(contradicted);
            log.error(
                    "Saga anomaly: {} stale provider answer(s) contradict a final payment decision; discarded "
                            + "(see payment_attempts with result FENCED)",
                    contradicted);
        }
    }
}
