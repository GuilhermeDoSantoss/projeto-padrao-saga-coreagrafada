package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import java.util.Map;

/**
 * Trace propagation across the asynchronous hops of the saga that no framework instruments on its own: the
 * outbox (a fact written now, published later by another thread or another process) and workers that resume
 * a stored fact (ADR-010).
 *
 * <p>The context travels with the fact as a W3C {@code traceparent}, never through a thread-local of the request,
 * so it survives the relay, a restart and a different instance. Without a tracer (tests, a service without
 * OpenTelemetry) {@link #NOOP} keeps every call cheap and side-effect free.
 */
public interface MessageTracing {

    /** Does nothing: no context is captured and no span is created. */
    MessageTracing NOOP = new MessageTracing() {
        @Override
        public W3cTraceContext current() {
            return W3cTraceContext.NONE;
        }

        @Override
        public TracedOperation start(String name, W3cTraceContext parent, Map<String, String> attributes) {
            return TracedOperation.NOOP;
        }
    };

    /** W3C context of the span active on this thread, or {@link W3cTraceContext#NONE}. */
    W3cTraceContext current();

    /**
     * Starts a span as a child of {@code parent}, or as the root of a new trace when {@code parent} is absent. The
     * span is not in scope until {@link TracedOperation#inScope} runs work with it, and must be ended by the caller.
     *
     * @param name low-cardinality span name (no identifiers)
     * @param attributes span attributes; identifiers belong here, never in metric tags
     */
    TracedOperation start(String name, W3cTraceContext parent, Map<String, String> attributes);
}
