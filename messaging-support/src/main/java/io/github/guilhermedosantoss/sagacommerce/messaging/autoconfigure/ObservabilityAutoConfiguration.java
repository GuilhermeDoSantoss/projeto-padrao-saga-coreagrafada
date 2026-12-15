package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import io.github.guilhermedosantoss.sagacommerce.messaging.observability.ActuatorObservationFilter;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.KafkaMessageContextInterceptor;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.KafkaRebalanceMetrics;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.OpenTelemetryAppenderInstaller;
import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MicrometerMessageTracing;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.util.ClassUtils;

/**
 * Observability plumbing shared by the three services (ADR-010). Everything here is generic: trace propagation
 * through the outbox, Kafka logging context, rebalance counts, the {@code saga.step} observer and filters that keep
 * probe traffic out of the trace backend. Each piece activates only when its library and bean are present, so a
 * service (or a test) without OpenTelemetry keeps working with no-op implementations.
 */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration",
            "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration",
            "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration"
        })
public class ObservabilityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SagaStepObserver sagaStepObserver(ObjectProvider<ObservationRegistry> registry) {
        return new SagaStepObserver(registry.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    /**
     * The Micrometer implementation when the service has a {@code Tracer} and a {@code Propagator}, otherwise the no-op
     * one, so every service can inject a {@link MessageTracing}. One method decides explicitly: two conditional beans
     * (one "on bean", one "on missing bean") would depend on the order in which their conditions are evaluated.
     */
    @Bean
    @ConditionalOnMissingBean
    MessageTracing messageTracing(ListableBeanFactory beans) {
        if (ClassUtils.isPresent(
                "io.micrometer.tracing.Tracer", ObservabilityAutoConfiguration.class.getClassLoader())) {
            MessageTracing micrometer = MicrometerMessageTracing.fromBeans(beans);
            if (micrometer != null) {
                return micrometer;
            }
        }
        return MessageTracing.NOOP;
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({OpenTelemetryAppender.class, OpenTelemetry.class})
    static class OpenTelemetryLoggingConfiguration {

        @Bean
        @ConditionalOnBean(OpenTelemetry.class)
        OpenTelemetryAppenderInstaller openTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
            return new OpenTelemetryAppenderInstaller(openTelemetry);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({ServerRequestObservationContext.class, ObservationRegistry.class})
    static class WebObservationConfiguration {

        @Bean
        ActuatorObservationFilter actuatorObservationFilter() {
            return new ActuatorObservationFilter();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RecordInterceptor.class)
    static class KafkaConfiguration {

        @Bean
        @ConditionalOnMissingBean(RecordInterceptor.class)
        KafkaMessageContextInterceptor kafkaMessageContextInterceptor(ObjectProvider<MeterRegistry> meters) {
            return new KafkaMessageContextInterceptor(meters.getIfAvailable());
        }

        @Bean
        @ConditionalOnBean(MeterRegistry.class)
        KafkaRebalanceMetrics kafkaRebalanceMetrics(MeterRegistry meters) {
            return new KafkaRebalanceMetrics(meters);
        }
    }
}
