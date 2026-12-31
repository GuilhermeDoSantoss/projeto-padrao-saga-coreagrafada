package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionSystemException;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    /** A commit without an answer may have been applied: repeating it is safe only with an Idempotency-Key. */
    @Test
    void onlyARequestThatCanBeRepeatedSafelyIsToldToRetry() {
        var adjustment = new MockHttpServletRequest("POST", "/api/v1/products/1/stock/adjustments");
        adjustment.addHeader("Idempotency-Key", "key-1");

        assertThat(unavailable(adjustment).getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("5");
        assertThat(unavailable(new MockHttpServletRequest("GET", "/api/v1/products"))
                        .getHeaders()
                        .getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("5");

        ResponseEntity<Object> product = unavailable(new MockHttpServletRequest("POST", "/api/v1/products"));
        assertThat(product.getStatusCode().value()).isEqualTo(503);
        assertThat(product.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        assertThat(((ProblemDetail) product.getBody()).getDetail()).contains("check the catalog");
    }

    private ResponseEntity<Object> unavailable(MockHttpServletRequest request) {
        return handler.handleDatabaseUnavailable(
                new TransactionSystemException("Could not commit JDBC transaction"), request);
    }
}
