package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.util.List;

/**
 * The same tracer stack as the services (Micrometer Tracing bridged to the OpenTelemetry SDK, W3C propagation), with
 * spans kept in memory so a test can check names, parents and trace ids.
 */
public final class OtelTestTracing implements AutoCloseable {

    public final InMemorySpanExporter spans = InMemorySpanExporter.create();
    private final SdkTracerProvider provider;
    public final Tracer tracer;
    public final OtelPropagator propagator;
    public final MicrometerMessageTracing messageTracing;

    public OtelTestTracing() {
        this(Sampler.alwaysOn());
    }

    /** @param sampler root sampling decision (the services use parent-based ratio sampling) */
    public OtelTestTracing(Sampler sampler) {
        provider = SdkTracerProvider.builder()
                .setSampler(Sampler.parentBased(sampler))
                .addSpanProcessor(SimpleSpanProcessor.create(spans))
                .build();
        io.opentelemetry.api.trace.Tracer otel = provider.get("test");
        tracer = new OtelTracer(otel, new OtelCurrentTraceContext(), event -> {});
        propagator = new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otel);
        messageTracing = new MicrometerMessageTracing(tracer, propagator);
    }

    public List<SpanData> finished() {
        return spans.getFinishedSpanItems();
    }

    @Override
    public void close() {
        provider.close();
    }
}
