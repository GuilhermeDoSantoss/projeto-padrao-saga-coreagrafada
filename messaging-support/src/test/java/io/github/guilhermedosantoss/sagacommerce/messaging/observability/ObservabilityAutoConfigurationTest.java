package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure.ObservabilityAutoConfiguration;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MicrometerMessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.OtelTestTracing;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * The {@link MessageTracing} implementation is chosen by one bean method, not by two conditional beans whose result
 * would depend on the order in which their conditions are evaluated: with a tracer the outbox must store the context,
 * without one every service still gets a working no-op.
 */
class ObservabilityAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ObservabilityAutoConfiguration.class));

    @Test
    void usesTheMicrometerImplementationWhenATracerAndAPropagatorExist() {
        try (OtelTestTracing otel = new OtelTestTracing()) {
            runner.withBean(Tracer.class, () -> otel.tracer)
                    .withBean(Propagator.class, () -> otel.propagator)
                    .run(context -> assertThat(context.getBean(MessageTracing.class))
                            .isInstanceOf(MicrometerMessageTracing.class));
        }
    }

    @Test
    void fallsBackToTheNoopImplementationWithoutATracer() {
        runner.run(context -> assertThat(context.getBean(MessageTracing.class)).isSameAs(MessageTracing.NOOP));
    }

    @Test
    void registersTheKafkaContextInterceptorTheStepObserverAndTheRebalanceCounter() {
        runner.withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new).run(context -> {
            assertThat(context.getBean(RecordInterceptor.class)).isInstanceOf(KafkaMessageContextInterceptor.class);
            assertThat(context).hasSingleBean(SagaStepObserver.class);
            assertThat(context).hasSingleBean(KafkaRebalanceMetrics.class);
            assertThat(context).hasSingleBean(ActuatorObservationFilter.class);
        });
    }
}
