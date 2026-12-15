package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ListableBeanFactory;

/**
 * {@link MessageTracing} on Micrometer Tracing, bridged to OpenTelemetry by Spring Boot. The W3C format comes from
 * the configured {@link Propagator} ({@code management.tracing.propagation.produce: w3c}), the same one used for
 * HTTP and Kafka headers, so a stored context and a header are interchangeable.
 */
public final class MicrometerMessageTracing implements MessageTracing {

    private static final Logger log = LoggerFactory.getLogger(MicrometerMessageTracing.class);
    private static final String TRACEPARENT = "traceparent";
    private static final String TRACESTATE = "tracestate";

    private final Tracer tracer;
    private final Propagator propagator;

    public MicrometerMessageTracing(Tracer tracer, Propagator propagator) {
        this.tracer = Objects.requireNonNull(tracer, "tracer");
        this.propagator = Objects.requireNonNull(propagator, "propagator");
    }

    /** The implementation backed by the context's tracer and propagator, or {@code null} when either is missing. */
    public static MessageTracing fromBeans(ListableBeanFactory beans) {
        Tracer tracer = beans.getBeanProvider(Tracer.class).getIfAvailable();
        Propagator propagator = beans.getBeanProvider(Propagator.class).getIfAvailable();
        return tracer == null || propagator == null ? null : new MicrometerMessageTracing(tracer, propagator);
    }

    @Override
    public W3cTraceContext current() {
        try {
            Span span = tracer.currentSpan();
            if (span == null) {
                return W3cTraceContext.NONE;
            }
            return inject(span.context());
        } catch (RuntimeException ex) { // telemetry must never fail a business transaction
            log.debug("Could not capture the trace context", ex);
            return W3cTraceContext.NONE;
        }
    }

    @Override
    public TracedOperation start(String name, W3cTraceContext parent, Map<String, String> attributes) {
        try {
            Span span;
            if (parent.isPresent()) {
                Map<String, String> carrier = new HashMap<>();
                carrier.put(TRACEPARENT, parent.traceparent());
                if (parent.tracestate() != null) {
                    carrier.put(TRACESTATE, parent.tracestate());
                }
                span = propagator.extract(carrier, Map::get).name(name).start();
            } else {
                span = tracer.spanBuilder().setNoParent().name(name).start();
            }
            attributes.forEach((key, value) -> {
                if (value != null) {
                    span.tag(key, value);
                }
            });
            return new SpanOperation(tracer, span);
        } catch (RuntimeException ex) {
            log.debug("Could not start span {}", name, ex);
            return TracedOperation.NOOP;
        }
    }

    private W3cTraceContext inject(TraceContext context) {
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return W3cTraceContext.of(carrier.get(TRACEPARENT), carrier.get(TRACESTATE));
    }

    /** Every tracing call is guarded: a failure in telemetry is logged and the work runs (or has run) unchanged. */
    private record SpanOperation(Tracer tracer, Span span) implements TracedOperation {

        @Override
        public <T> T inScope(Supplier<T> work) {
            Tracer.SpanInScope scope;
            try {
                scope = tracer.withSpan(span);
            } catch (RuntimeException ex) {
                log.debug("Could not put the span in scope; running without it", ex);
                return work.get();
            }
            try {
                return work.get();
            } finally {
                try {
                    scope.close();
                } catch (RuntimeException ex) {
                    log.debug("Could not close the span scope", ex);
                }
            }
        }

        @Override
        public void fail(Throwable failure) {
            try {
                span.error(failure);
            } catch (RuntimeException ex) {
                log.debug("Could not record the failure on the span", ex);
            }
        }

        @Override
        public void end() {
            try {
                span.end();
            } catch (RuntimeException ex) {
                log.debug("Could not end the span", ex);
            }
        }
    }
}
