package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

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
}
