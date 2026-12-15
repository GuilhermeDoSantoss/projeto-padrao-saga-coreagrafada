package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Observes one local step of the saga (create an order, reserve stock, request a payment, release a reservation, ...)
 * as a {@code saga.step} observation (ADR-010): one span named after the step, child of the active span (HTTP request,
 * Kafka consumer or worker), and one timer with a percentile histogram.
 *
 * <p>Cardinality: the timer is tagged only with {@code step} (a constant chosen by the adapter) and {@code outcome}
 * (a small enum such as {@code APPLIED}, {@code NO_OP}, {@code ANOMALY}, {@code DUPLICATE}); identifiers (order,
 * event, reservation, payment) are high-cardinality values recorded on the span only.
 */
public final class SagaStepObserver {

    public static final String NAME = "saga.step";

    private static final Logger log = LoggerFactory.getLogger(SagaStepObserver.class);
    public static final String RECONCILIATION = "saga.reconciliation";

    private final ObservationRegistry registry;

    public SagaStepObserver(ObservationRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** Observer that records nothing, for tests and services without observability. */
    public static SagaStepObserver noop() {
        return new SagaStepObserver(ObservationRegistry.NOOP);
    }

    /**
     * Observes one run of a local reconciliation job as {@code saga.reconciliation{task,outcome}} (span and timer).
     * Each run is the root of its own trace: it is not part of any order's saga. The tag is {@code task}, not
     * {@code job}: Prometheus owns {@code job} (the scrape job) and renames a conflicting tag to {@code exported_job},
     * so rules and dashboards grouping by {@code job} saw only "saga-services" (final review).
     *
     * @param job low-cardinality job name, e.g. {@code orders}
     */
    public <T> T reconciliation(String job, Supplier<T> work) {
        Observation observation = Observation.createNotStarted(RECONCILIATION, registry)
                .contextualName("reconciliation " + job)
                .lowCardinalityKeyValue("task", job)
                .start();
        T result;
        try (Observation.Scope scope = observation.openScope()) {
            result = work.get();
        } catch (RuntimeException ex) {
            safely(() -> {
                observation.lowCardinalityKeyValue("outcome", "FAILED");
                observation.error(ex);
            });
            safely(observation::stop);
            throw ex;
        }
        safely(() -> observation.lowCardinalityKeyValue("outcome", "COMPLETED"));
        safely(observation::stop);
        return result;
    }

    /**
     * Runs {@code work} inside the step's observation.
     *
     * @param step low-cardinality step name, e.g. {@code stock.reserve}
     * @param identifiers span-only attributes, e.g. {@code saga.order.id}
     * @param outcome maps the result to a low-cardinality outcome tag
     */
    public <T> T observe(String step, Map<String, String> identifiers, Supplier<T> work, Function<T, String> outcome) {
        return observe(step, identifiers, work, outcome, result -> Map.of());
    }

    /**
     * As {@link #observe(String, Map, Supplier, Function)}, adding span attributes known only from the result (for
     * example the id of the order just created).
     */
    public <T> T observe(
            String step,
            Map<String, String> identifiers,
            Supplier<T> work,
            Function<T, String> outcome,
            Function<T, Map<String, String>> resultIdentifiers) {
        Observation observation = Observation.createNotStarted(NAME, registry)
                .contextualName(step)
                .lowCardinalityKeyValue("step", step);
        identifiers.forEach((key, value) -> {
            if (value != null) {
                observation.highCardinalityKeyValue(key, value);
            }
        });
        observation.start();
        T result;
        try (Observation.Scope scope = observation.openScope()) {
            result = work.get();
        } catch (RuntimeException ex) {
            safely(() -> {
                observation.lowCardinalityKeyValue("outcome", "FAILED");
                observation.error(ex);
            });
            safely(observation::stop);
            throw ex;
        }
        // the step already happened (and may have committed): telemetry problems from here on are only logged
        safely(() -> {
            observation.lowCardinalityKeyValue("outcome", Objects.toString(outcome.apply(result), "UNKNOWN"));
            resultIdentifiers.apply(result).forEach((key, value) -> {
                if (value != null) {
                    observation.highCardinalityKeyValue(key, value);
                }
            });
        });
        safely(observation::stop);
        return result;
    }

    /** Runs telemetry bookkeeping; a failure there is logged and never reaches the business code. */
    static void safely(Runnable telemetry) {
        try {
            telemetry.run();
        } catch (RuntimeException ex) {
            log.debug("Observation bookkeeping failed; the step result is unaffected", ex);
        }
    }
}
