package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MessageTracingTest {

    private static final String PARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final OtelTestTracing otel = new OtelTestTracing();
    private final MessageTracing tracing = otel.messageTracing;

    @AfterEach
    void close() {
        otel.close();
    }

    @Test
    void capturesTheW3cContextOfTheActiveSpan() {
        Span request = otel.tracer.nextSpan().name("http post").start();
        W3cTraceContext captured;
        try (Tracer.SpanInScope ignored = otel.tracer.withSpan(request)) {
            captured = tracing.current();
        } finally {
            request.end();
        }
        assertThat(captured.isPresent()).isTrue();
        assertThat(captured.traceparent())
                .startsWith("00-" + request.context().traceId() + "-"
                        + request.context().spanId() + "-")
                // flags 01 (sampled) or 03 (sampled + random trace id, W3C Trace Context level 2)
                .matches(".*-0[13]$");
    }

    @Test
    void anUnsampledRequestStillPropagatesItsContextAndItsDecision() {
        // with 10% sampling most requests are not recorded; their context must still travel, flagged "not sampled",
        // or every downstream service would start a fragment of a trace with its own sampling decision
        try (OtelTestTracing unsampled = new OtelTestTracing(io.opentelemetry.sdk.trace.samplers.Sampler.alwaysOff())) {
            Span request = unsampled.tracer.nextSpan().name("http post").start();
            W3cTraceContext captured;
            try (Tracer.SpanInScope ignored = unsampled.tracer.withSpan(request)) {
                captured = unsampled.messageTracing.current();
            } finally {
                request.end();
            }
            assertThat(captured.isPresent()).as("context captured").isTrue();
            // flags: bit 0 (sampled) off; OpenTelemetry may set bit 1 (random trace id)
            assertThat(captured.traceparent())
                    .matches(".*-0[02]$")
                    .contains(request.context().traceId());

            TracedOperation publish = unsampled.messageTracing.start("outbox publish", captured, Map.of());
            W3cTraceContext inside = publish.inScope(unsampled.messageTracing::current);
            publish.end();
            assertThat(inside.traceId()).as("same trace downstream").isEqualTo(captured.traceId());
            assertThat(inside.traceparent()).as("still not sampled").matches(".*-0[02]$");
            assertThat(unsampled.finished()).as("nothing exported").isEmpty();
        }
    }

    @Test
    void capturesNothingOutsideASpan() {
        assertThat(tracing.current()).isEqualTo(W3cTraceContext.NONE);
    }

    @Test
    void aSpanStartedFromAStoredContextIsItsChildInTheSameTrace() {
        TracedOperation publish =
                tracing.start("outbox publish", W3cTraceContext.of(PARENT, null), Map.of("saga.order.id", "order-1"));
        W3cTraceContext inside = publish.inScope(tracing::current);
        publish.end();

        SpanData span = otel.finished().getFirst();
        assertThat(span.getName()).isEqualTo("outbox publish");
        assertThat(span.getTraceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(span.getParentSpanId()).isEqualTo("00f067aa0ba902b7");
        assertThat(span.getAttributes().asMap().toString()).contains("saga.order.id=order-1");
        assertThat(inside.traceId()).as("work in scope sees the new span").isEqualTo(span.getTraceId());
        assertThat(inside.traceparent()).contains(span.getSpanId());
    }

    @Test
    void withoutAStoredContextTheSpanStartsANewTraceEvenIfAnotherSpanIsActive() {
        Span unrelated = otel.tracer.nextSpan().name("unrelated").start();
        try (Tracer.SpanInScope ignored = otel.tracer.withSpan(unrelated)) {
            TracedOperation root = tracing.start("payment attempt", W3cTraceContext.NONE, Map.of());
            root.end();
        } finally {
            unrelated.end();
        }
        SpanData root = otel.finished().stream()
                .filter(span -> span.getName().equals("payment attempt"))
                .findFirst()
                .orElseThrow();
        assertThat(root.getParentSpanId()).isEqualTo("0000000000000000");
        assertThat(root.getTraceId()).isNotEqualTo(unrelated.context().traceId());
    }

    @Test
    void theContextDoesNotLeakToTheNextWorkOnTheSameThread() {
        TracedOperation first = tracing.start("first", W3cTraceContext.of(PARENT, null), Map.of());
        first.inScope(() -> null);
        first.end();
        assertThat(tracing.current()).as("scope closed").isEqualTo(W3cTraceContext.NONE);
    }

    @Test
    void contextsOfConcurrentWorkStayIndependent() {
        String a = "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-00f067aa0ba902b7-01";
        String b = "00-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb-00f067aa0ba902b7-01";
        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> traceIdInside(a));
        CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> traceIdInside(b));
        assertThat(first.join()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(second.join()).isEqualTo("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
    }

    private String traceIdInside(String parent) {
        TracedOperation operation = tracing.start("work", W3cTraceContext.of(parent, null), Map.of());
        try {
            return operation.inScope(() -> {
                try {
                    Thread.sleep(50); // overlap the two workers
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return tracing.current().traceId();
            });
        } finally {
            operation.end();
        }
    }

    @Test
    void aFailureIsRecordedOnTheSpanAndRethrownUnchanged() {
        TracedOperation operation = tracing.start("failing", W3cTraceContext.NONE, Map.of());
        assertThatIllegalStateException()
                .isThrownBy(() -> operation.inScope(() -> {
                    throw new IllegalStateException("boom");
                }));
        operation.fail(new IllegalStateException("boom"));
        operation.end();
        assertThat(otel.finished().getFirst().getStatus().getStatusCode().name())
                .isEqualTo("ERROR");
    }

    @Test
    void theNoopImplementationOnlyRunsTheWork() {
        assertThat(MessageTracing.NOOP.current()).isEqualTo(W3cTraceContext.NONE);
        TracedOperation operation = MessageTracing.NOOP.start("x", W3cTraceContext.of(PARENT, null), Map.of());
        assertThat(operation.inScope(() -> 42)).isEqualTo(42);
    }
}
