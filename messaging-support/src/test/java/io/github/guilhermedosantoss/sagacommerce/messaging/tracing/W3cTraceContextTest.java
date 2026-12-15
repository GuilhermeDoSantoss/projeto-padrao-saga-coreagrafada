package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class W3cTraceContextTest {

    private static final String VALID = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void keepsAValidContextAndExposesItsTraceId() {
        W3cTraceContext context = W3cTraceContext.of(VALID, "vendor=1");
        assertThat(context.isPresent()).isTrue();
        assertThat(context.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(context.tracestate()).isEqualTo("vendor=1");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "garbage",
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01", // upper case is not W3C
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7", // missing flags
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01; DROP TABLE"
            })
    void dropsAnInvalidContextInsteadOfFailingTheFlow(String traceparent) {
        W3cTraceContext context = W3cTraceContext.of(traceparent, "vendor=1");
        assertThat(context).isEqualTo(W3cTraceContext.NONE);
        assertThat(context.traceId()).isNull();
    }

    @Test
    void dropsAnOversizedTracestateButKeepsTheParent() {
        W3cTraceContext context = W3cTraceContext.of(VALID, "x".repeat(600));
        assertThat(context.traceparent()).isEqualTo(VALID);
        assertThat(context.tracestate()).isNull();
    }
}
