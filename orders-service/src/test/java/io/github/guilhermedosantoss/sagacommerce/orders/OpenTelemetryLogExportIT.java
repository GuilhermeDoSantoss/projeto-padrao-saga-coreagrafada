package io.github.guilhermedosantoss.sagacommerce.orders;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.LoggerContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * PEND-F6-08: the OTLP log path (logback-spring.xml, appender {@code opentelemetry-logback-appender-1.0}, an "-alpha"
 * library) had no test in CI: only the observability smoke test proved that logs reach Loki. This test uses the
 * service's real logging configuration and swaps only the exporter for an in-memory one, so a version bump that
 * changes the appender's behaviour fails the build. The three services share the same logback-spring.xml.
 */
@SpringBootTest(properties = "saga.messaging.outbox.relay.enabled=false")
@Import(TestcontainersConfiguration.class)
class OpenTelemetryLogExportIT {

    @Autowired
    private OpenTelemetry serviceOpenTelemetry;

    @Test
    void logRecordsAreExportedWithTheirTraceAndOnlyTheConfiguredMdcKeys() {
        assertThat(((LoggerContext) LoggerFactory.getILoggerFactory())
                        .getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
                        .getAppender("OTEL"))
                .as("logback-spring.xml attaches the OTEL appender to the root logger")
                .isInstanceOf(OpenTelemetryAppender.class);
        InMemoryLogRecordExporter exporter = InMemoryLogRecordExporter.create();
        OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
                .setTracerProvider(SdkTracerProvider.builder().build())
                .setLoggerProvider(SdkLoggerProvider.builder()
                        .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                        .build())
                .build();
        Span span = sdk.getTracer("pend-f6-08").spanBuilder("log export").startSpan();
        java.util.List<LogRecordData> exported;
        try {
            OpenTelemetryAppender.install(sdk);
            try (Scope scope = span.makeCurrent();
                    MDC.MDCCloseable order = MDC.putCloseable("orderId", "0194b9a6-0000-7000-8000-000000000001");
                    MDC.MDCCloseable secret = MDC.putCloseable("password", "must-not-be-exported")) {
                LoggerFactory.getLogger("saga.test.log-export").info("log export probe");
            }
            exported = exporter.getFinishedLogRecordItems(); // before close: shutdown clears the exporter
        } finally {
            span.end();
            OpenTelemetryAppender.install(serviceOpenTelemetry); // back to the service's own SDK
            sdk.close();
        }

        LogRecordData record = exported.stream()
                .filter(r -> "log export probe".equals(r.getBodyValue().asString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the log record was not exported; exported: "
                        + exported.stream()
                                .map(r -> r.getInstrumentationScopeInfo().getName() + ":" + r.getBodyValue())
                                .toList()));
        assertThat(record.getSpanContext().getTraceId())
                .as("correlated with the active trace (Loki → Jaeger link)")
                .isEqualTo(span.getSpanContext().getTraceId());
        assertThat(record.getSpanContext().getSpanId())
                .isEqualTo(span.getSpanContext().getSpanId());
        assertThat(record.getAttributes().get(AttributeKey.stringKey("orderId")))
                .isEqualTo("0194b9a6-0000-7000-8000-000000000001");
        assertThat(record.getAttributes().asMap().keySet())
                .as("only the MDC keys listed in captureMdcAttributes leave the process")
                .noneMatch(key -> key.getKey().contains("password"));
        assertThat(record.getSeverityText()).isEqualTo("INFO");
    }
}
