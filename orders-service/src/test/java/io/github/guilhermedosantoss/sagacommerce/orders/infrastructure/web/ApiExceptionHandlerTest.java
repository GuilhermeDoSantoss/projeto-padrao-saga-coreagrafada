package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.TracedOperation;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.W3cTraceContext;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    /** A status outside the HttpStatus enum (e.g. 499 from a proxy or library) must not turn into a 500. */
    @Test
    void enrichesProblemsWithNonStandardStatuses() {
        ProblemDetail body = ProblemDetail.forStatus(499);

        ResponseEntity<Object> response = handler.handleExceptionInternal(
                new IllegalStateException("client closed request"),
                body,
                new HttpHeaders(),
                HttpStatusCode.valueOf(499),
                new ServletWebRequest(new MockHttpServletRequest("GET", "/api/v1/orders")));

        assertThat(response).isNotNull();
        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertThat(problem.getProperties()).containsEntry("code", "HTTP_499");
        assertThat(problem.getType()).hasToString("urn:saga-commerce:problem:http-499");
        assertThat(problem.getInstance()).hasToString("/api/v1/orders");
    }

    /** PEND-F6-02: the trace id of the request, and nothing when there is no trace context. */
    @Test
    void addsTheTraceIdOfTheRequestWhenThereIsOne() {
        MessageTracing tracing = new MessageTracing() {
            @Override
            public W3cTraceContext current() {
                return W3cTraceContext.of("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01", null);
            }

            @Override
            public TracedOperation start(String name, W3cTraceContext parent, Map<String, String> attributes) {
                return TracedOperation.NOOP;
            }
        };

        ProblemDetail traced = problemOf(new ApiExceptionHandler(tracing));
        ProblemDetail untraced = problemOf(new ApiExceptionHandler());

        assertThat(traced.getProperties()).containsEntry("traceId", "4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(untraced.getProperties()).doesNotContainKey("traceId");
    }

    private static ProblemDetail problemOf(ApiExceptionHandler handler) {
        ResponseEntity<Object> response = handler.handleExceptionInternal(
                new IllegalStateException("boom"),
                ProblemDetail.forStatus(409),
                new HttpHeaders(),
                HttpStatusCode.valueOf(409),
                new ServletWebRequest(new MockHttpServletRequest("POST", "/api/v1/orders")));
        return (ProblemDetail) response.getBody();
    }
}
