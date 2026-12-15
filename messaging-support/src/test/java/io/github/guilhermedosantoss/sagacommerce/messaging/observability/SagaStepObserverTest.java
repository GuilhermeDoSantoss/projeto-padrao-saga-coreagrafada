package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SagaStepObserverTest {

    private static final Set<String> ALLOWED_TAGS = Set.of("step", "outcome", "error", "job");

    @Test
    void recordsAStepWithItsOutcomeAndKeepsIdentifiersOffTheMetric() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
        SagaStepObserver steps = new SagaStepObserver(registry);

        for (int i = 0; i < 20; i++) {
            String order = UUID.randomUUID().toString();
            steps.observe(
                    "stock.reserve",
                    Map.of(
                            "saga.order.id",
                            order,
                            "messaging.message.id",
                            UUID.randomUUID().toString()),
                    () -> "RESERVED",
                    outcome -> outcome,
                    outcome -> Map.of("saga.reservation.id", UUID.randomUUID().toString()));
        }

        var timer = meters.get(SagaStepObserver.NAME)
                .tag("step", "stock.reserve")
                .tag("outcome", "RESERVED")
                .timer();
        assertThat(timer.count()).isEqualTo(20);
        // cardinality: twenty orders, one series; no identifier among the tag keys or values
        assertThat(meters.find(SagaStepObserver.NAME).timers()).hasSize(1);
        for (Meter meter : meters.getMeters()) {
            Set<String> keys = meter.getId().getTags().stream().map(Tag::getKey).collect(Collectors.toSet());
            assertThat(ALLOWED_TAGS).containsAll(keys);
            meter.getId().getTags().forEach(tag -> assertThat(tag.getValue()).doesNotMatch("[0-9a-f-]{36}"));
        }
    }

    /**
     * The reconciliation timer must not use a tag Prometheus owns ({@code job}, {@code instance}): a scraped
     * {@code job} tag becomes {@code exported_job}, and the rules and dashboards that grouped by {@code job} saw
     * only the scrape job.
     */
    @Test
    void theReconciliationIsTaggedWithItsTaskAndNoReservedPrometheusLabel() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));

        new SagaStepObserver(registry).reconciliation("payments", () -> "done");

        var timer = meters.get(SagaStepObserver.RECONCILIATION).timer();
        Set<String> keys = timer.getId().getTags().stream().map(Tag::getKey).collect(Collectors.toSet());
        assertThat(keys).contains("task").doesNotContain("job", "instance");
        assertThat(timer.getId().getTag("task")).isEqualTo("payments");
    }

    @Test
    void theIdentifiersAreHighCardinalityValuesForTheSpanOnly() {
        TestObservationRegistry registry = TestObservationRegistry.create();
        new SagaStepObserver(registry)
                .observe("order.confirm", Map.of("saga.order.id", "order-1"), () -> "APPLIED", r -> r);

        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(SagaStepObserver.NAME)
                .that()
                .hasContextualNameEqualTo("order.confirm")
                .hasLowCardinalityKeyValue("step", "order.confirm")
                .hasLowCardinalityKeyValue("outcome", "APPLIED")
                .hasHighCardinalityKeyValue("saga.order.id", "order-1")
                .doesNotHaveLowCardinalityKeyValueWithKey("saga.order.id");
    }

    @Test
    void aFailureIsRecordedAndRethrown() {
        TestObservationRegistry registry = TestObservationRegistry.create();
        SagaStepObserver steps = new SagaStepObserver(registry);

        assertThatIllegalStateException()
                .isThrownBy(() -> steps.observe(
                        "stock.release",
                        Map.of(),
                        () -> {
                            throw new IllegalStateException("database down");
                        },
                        r -> "never"));

        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(SagaStepObserver.NAME)
                .that()
                .hasLowCardinalityKeyValue("outcome", "FAILED")
                .hasError();
    }

    @Test
    void aTelemetryFailureAfterTheStepNeverReachesTheCaller() {
        // review R6-02: the step may already have committed; a failing outcome mapper must not turn it into an error
        TestObservationRegistry registry = TestObservationRegistry.create();
        SagaStepObserver steps = new SagaStepObserver(registry);

        String result = steps.observe(
                "order.create",
                Map.of(),
                () -> "CREATED",
                r -> {
                    throw new IllegalStateException("mapper bug");
                },
                r -> java.util.Collections.singletonMap("saga.order.id", null));

        assertThat(result).isEqualTo("CREATED");
        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(SagaStepObserver.NAME)
                .that()
                .hasBeenStopped();
    }

    @Test
    void aReconciliationRunIsItsOwnObservation() {
        TestObservationRegistry registry = TestObservationRegistry.create();
        int result = new SagaStepObserver(registry).reconciliation("payments", () -> 3);

        assertThat(result).isEqualTo(3);
        TestObservationRegistryAssert.assertThat(registry)
                .hasObservationWithNameEqualTo(SagaStepObserver.RECONCILIATION)
                .that()
                .hasLowCardinalityKeyValue("task", "payments")
                .hasLowCardinalityKeyValue("outcome", "COMPLETED");
    }

    @Test
    void theNoopObserverOnlyRunsTheWork() {
        assertThat(SagaStepObserver.noop().observe("x", Map.of(), () -> 1, String::valueOf))
                .isEqualTo(1);
    }
}
