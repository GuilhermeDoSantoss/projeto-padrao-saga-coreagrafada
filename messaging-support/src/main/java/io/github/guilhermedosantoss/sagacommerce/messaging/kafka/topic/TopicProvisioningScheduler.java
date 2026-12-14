package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.ExponentialBackoff;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * Provisions the owned topics once the application is ready and keeps retrying with capped
 * exponential backoff while the broker is unavailable.
 *
 * <p>The service therefore starts even when Kafka is down: business writes keep accumulating in the
 * transactional outbox (ADR-005), and topics appear as soon as the broker comes back.
 */
public final class TopicProvisioningScheduler implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TopicProvisioningScheduler.class);

    private final TopicProvisioner provisioner;
    private final List<TopicSpec> specs;
    private final ExponentialBackoff backoff;
    private final ScheduledExecutorService executor;
    private final AtomicReference<State> state = new AtomicReference<>(State.pending());
    private final AtomicBoolean started = new AtomicBoolean();

    public TopicProvisioningScheduler(TopicProvisioner provisioner, List<TopicSpec> specs, ExponentialBackoff backoff) {
        this.provisioner = Objects.requireNonNull(provisioner, "provisioner");
        this.specs = List.copyOf(specs);
        this.backoff = Objects.requireNonNull(backoff, "backoff");
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "saga-topic-provisioner");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        start();
    }

    /** Starts provisioning asynchronously. Safe to call more than once. */
    public void start() {
        if (started.compareAndSet(false, true)) {
            executor.execute(() -> attempt(1));
        }
    }

    /** Current provisioning state, used by the health indicator. */
    public State state() {
        return state.get();
    }

    private void attempt(int attempt) {
        try {
            ProvisioningReport report = provisioner.provision(specs);
            state.set(State.provisioned(attempt, report));
            log.info(
                    "Kafka topics provisioned after {} attempt(s): created={}, alreadyPresent={}",
                    attempt,
                    report.created(),
                    report.alreadyPresent());
            report.drift().forEach(drift -> log.warn("Kafka topic drift (not modified automatically): {}", drift));
        } catch (RuntimeException ex) {
            Duration delay = backoff.delayAfter(attempt);
            state.set(State.retrying(attempt, ex.getMessage()));
            log.warn(
                    "Kafka topic provisioning attempt {} failed ({}); retrying in {}", attempt, ex.getMessage(), delay);
            if (!executor.isShutdown()) {
                executor.schedule(() -> attempt(attempt + 1), delay.toMillis(), TimeUnit.MILLISECONDS);
            }
        }
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    /** Provisioning phase. */
    public enum Phase {
        PENDING,
        RETRYING,
        PROVISIONED
    }

    /**
     * Snapshot of the provisioning progress.
     *
     * @param phase current phase
     * @param attempts attempts made so far
     * @param lastError message of the last failure, if any
     * @param report result of the successful run, if any
     */
    public record State(Phase phase, int attempts, String lastError, ProvisioningReport report) {

        static State pending() {
            return new State(Phase.PENDING, 0, null, null);
        }

        static State retrying(int attempts, String error) {
            return new State(Phase.RETRYING, attempts, error, null);
        }

        static State provisioned(int attempts, ProvisioningReport report) {
            return new State(Phase.PROVISIONED, attempts, null, report);
        }
    }
}
