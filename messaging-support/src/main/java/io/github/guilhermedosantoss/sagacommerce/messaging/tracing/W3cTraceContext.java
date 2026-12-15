package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import java.util.regex.Pattern;

/**
 * A W3C trace context as stored next to a fact (outbox row, payment) and carried in Kafka headers (ADR-010).
 *
 * <p>Only syntactically valid {@code traceparent} values are kept: a malformed value read from a header or a column
 * is dropped, so it can never break the business flow; the work then starts a new trace instead.
 *
 * @param traceparent {@code version-traceid-parentid-flags}, or {@code null} when there is no context
 * @param tracestate vendor state, or {@code null}
 */
public record W3cTraceContext(String traceparent, String tracestate) {

    // declared before NONE: the canonical constructor reads them while NONE is being created
    private static final Pattern TRACEPARENT = Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
    private static final int MAX_TRACESTATE_LENGTH = 512;

    /** No trace context: the next span starts a new trace. */
    public static final W3cTraceContext NONE = new W3cTraceContext(null, null);

    public W3cTraceContext {
        if (traceparent == null || !TRACEPARENT.matcher(traceparent).matches()) {
            traceparent = null;
            tracestate = null;
        } else if (tracestate != null && (tracestate.isBlank() || tracestate.length() > MAX_TRACESTATE_LENGTH)) {
            tracestate = null;
        }
    }

    /** Context from stored or received values; invalid or missing values give {@link #NONE}. */
    public static W3cTraceContext of(String traceparent, String tracestate) {
        W3cTraceContext context = new W3cTraceContext(traceparent, tracestate);
        return context.isPresent() ? context : NONE;
    }

    public boolean isPresent() {
        return traceparent != null;
    }

    /** The 32-hex trace id, or {@code null}. */
    public String traceId() {
        return traceparent == null ? null : traceparent.substring(3, 35);
    }
}
