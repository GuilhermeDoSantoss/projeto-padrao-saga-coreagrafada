package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import java.util.Objects;
import org.springframework.beans.factory.InitializingBean;

/**
 * Connects the {@code OTEL} appender declared in each service's {@code logback-spring.xml} to the OpenTelemetry SDK
 * built by Spring Boot, so log records are exported over OTLP (to the Collector, then Loki) with their trace and span
 * ids (ADR-010). Without an OTLP logging endpoint the SDK has no exporter and records are dropped after the console
 * appender wrote them: logging never depends on the telemetry backend being up.
 */
public final class OpenTelemetryAppenderInstaller implements InitializingBean {

    private final OpenTelemetry openTelemetry;

    public OpenTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
        this.openTelemetry = Objects.requireNonNull(openTelemetry, "openTelemetry");
    }

    @Override
    public void afterPropertiesSet() {
        OpenTelemetryAppender.install(openTelemetry);
    }
}
