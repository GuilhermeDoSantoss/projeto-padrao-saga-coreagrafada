package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.GetOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.IdempotencyKeyReusedException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.OrderNotFoundException;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.OrderView;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderCommand;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderResult;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** HTTP contract of the Orders API: status codes, headers and RFC 9457 bodies. */
@WebMvcTest(OrderController.class)
// the controller observes order creation; the slice gets a no-op observer, the use case is mocked
@Import({JsonInputConfiguration.class, OrderControllerTest.Observability.class})
class OrderControllerTest {

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class Observability {
        @org.springframework.context.annotation.Bean
        io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver sagaStepObserver() {
            return io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver.noop();
        }
    }

    private static final UUID ORDER = UUID.fromString("0194b9a6-0000-7000-8000-000000000001");
    private static final Instant CREATED = Instant.parse("2026-12-14T10:00:00Z");
    private static final String BODY = """
            {"customerId":"demo-customer-001","productId":"0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33",
             "quantity":2,"paymentType":"PIX"}""";

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private PlaceOrderUseCase placeOrder;

    @MockitoBean
    private GetOrderUseCase getOrder;

    @Test
    void createdOrderReturns201WithRelativeLocationAndPendingBody() {
        given(placeOrder.execute(any()))
                .willReturn(new PlaceOrderResult(new OrderId(ORDER), OrderStatus.PENDING, CREATED, false));

        MvcTestResult result = post("key-00000001", BODY);

        assertThat(result)
                .hasStatus(201)
                .hasHeader("Location", "/api/v1/orders/" + ORDER)
                .hasHeader("Idempotent-Replayed", "false");
        assertThat(result).bodyJson().extractingPath("$.orderId").isEqualTo(ORDER.toString());
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("PENDING");
        assertThat(result).bodyJson().extractingPath("$.createdAt").isEqualTo("2026-12-14T10:00:00Z");

        ArgumentCaptor<PlaceOrderCommand> command = ArgumentCaptor.forClass(PlaceOrderCommand.class);
        Mockito.verify(placeOrder).execute(command.capture());
        assertThat(command.getValue().idempotencyKey()).isEqualTo(new IdempotencyKey("key-00000001"));
        assertThat(command.getValue().quantity().value()).isEqualTo(2);
    }

    @Test
    void replayIsFlaggedInTheHeader() {
        given(placeOrder.execute(any()))
                .willReturn(new PlaceOrderResult(new OrderId(ORDER), OrderStatus.PENDING, CREATED, true));

        assertThat(post("key-00000001", BODY)).hasStatus(201).hasHeader("Idempotent-Replayed", "true");
    }

    @Test
    void missingIdempotencyKeyIs400() {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY)
                .exchange();

        assertProblem(result, 400, "MISSING_PARAMETER");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("Idempotency-Key");
        verifyNoInteractions(placeOrder);
    }

    @Test
    void malformedIdempotencyKeyIs400() {
        assertProblem(post("short", BODY), 400, "VALIDATION_FAILED");
        assertProblem(post("has spaces in it", BODY), 400, "VALIDATION_FAILED");
        verifyNoInteractions(placeOrder);
    }

    @Test
    void invalidFieldsAre400WithValidationErrors() {
        MvcTestResult result = post("key-00000001", """
                {"customerId":"x","productId":"not-a-uuid","quantity":0,"paymentType":"BOLETO"}""");

        assertProblem(result, 400, "VALIDATION_FAILED");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.validationErrors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("customerId", "productId", "quantity", "paymentType");
        verifyNoInteractions(placeOrder);
    }

    @Test
    void missingFieldsAndUnknownFieldsAre400() {
        assertProblem(post("key-00000001", "{\"customerId\":\"demo-customer-001\"}"), 400, "VALIDATION_FAILED");
        // the client may not set a price: unknown fields are rejected, not silently ignored
        assertProblem(post("key-00000001", BODY.replace("}", ",\"unitPriceCents\":1}")), 400, "MALFORMED_REQUEST");
        assertProblem(post("key-00000001", "{not json"), 400, "MALFORMED_REQUEST");
        verifyNoInteractions(placeOrder);
    }

    @Test
    void quantityMustBeAJsonIntegerNotADecimalOrAString() {
        assertProblem(
                post("key-00000001", BODY.replace("\"quantity\":2", "\"quantity\":2.7")), 400, "MALFORMED_REQUEST");
        assertProblem(
                post("key-00000001", BODY.replace("\"quantity\":2", "\"quantity\":\"2\"")), 400, "MALFORMED_REQUEST");
        verifyNoInteractions(placeOrder);
    }

    @Test
    void reusedKeyWithAnotherPayloadIs409() {
        given(placeOrder.execute(any()))
                .willThrow(new IdempotencyKeyReusedException(new IdempotencyKey("key-00000001")));

        assertProblem(post("key-00000001", BODY), 409, "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void unavailableDatabaseIs503WithRetryAfter() {
        given(placeOrder.execute(any())).willThrow(new CannotCreateTransactionException("Connection is not available"));

        MvcTestResult result = post("key-00000001", BODY);

        assertProblem(result, 503, "SERVICE_UNAVAILABLE");
        assertThat(result).hasHeader("Retry-After", "5");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().doesNotContain("Connection");
    }

    /**
     * A connection lost inside the transaction: the rollback fails too and its exception replaces the original one.
     * Still a database outage, so the client must get 503 and the hint to retry with the same key, never a 500.
     */
    @ParameterizedTest
    @MethodSource("connectionLostInsideTheTransaction")
    void aConnectionLostInsideTheTransactionIsAlso503(RuntimeException lost) {
        given(placeOrder.execute(any())).willThrow(lost);

        MvcTestResult result = post("key-00000001", BODY);

        assertProblem(result, 503, "SERVICE_UNAVAILABLE");
        assertThat(result).hasHeader("Retry-After", "5");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("same Idempotency-Key");
    }

    static Stream<RuntimeException> connectionLostInsideTheTransaction() {
        SQLException closed = new SQLException("Connection is closed");
        return Stream.of(
                new JpaSystemException(
                        new org.hibernate.TransactionException("Unable to rollback against JDBC Connection", closed)),
                new TransactionSystemException("Could not commit JPA transaction", closed),
                new RecoverableDataAccessException("Communications link failure", closed));
    }

    /** Other JPA failures are defects of the service, not an outage: a retry would not help. */
    @Test
    void anyOtherJpaFailureIsStill500() {
        given(placeOrder.execute(any()))
                .willThrow(new JpaSystemException(new org.hibernate.HibernateException("mapping")));

        assertProblem(post("key-00000001", BODY), 500, "INTERNAL_ERROR");
    }

    @Test
    void unexpectedErrorsAre500WithoutInternals() throws Exception {
        given(placeOrder.execute(any())).willThrow(new IllegalStateException("SELECT * FROM secret_table"));

        MvcTestResult result = post("key-00000001", BODY);

        assertProblem(result, 500, "INTERNAL_ERROR");
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("secret_table", "IllegalStateException", "at io.github");
    }

    @Test
    void getReturnsTheOrderAndOmitsNotApplicableFields() {
        given(getOrder.execute(new OrderId(ORDER)))
                .willReturn(new OrderView(
                        ORDER,
                        "demo-customer-001",
                        UUID.randomUUID(),
                        2,
                        "PIX",
                        "PENDING",
                        null,
                        null,
                        null,
                        CREATED,
                        CREATED));

        MvcTestResult result = mvc.get().uri("/api/v1/orders/{id}", ORDER).exchange();

        assertThat(result).hasStatus(200);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("PENDING");
        assertThat(result).bodyJson().doesNotHavePath("$.cancellationReason");
        assertThat(result).bodyJson().doesNotHavePath("$.totalAmountCents");
    }

    @Test
    void unknownOrderIs404AndMalformedIdIs400() {
        given(getOrder.execute(new OrderId(ORDER))).willThrow(new OrderNotFoundException(new OrderId(ORDER)));

        assertProblem(mvc.get().uri("/api/v1/orders/{id}", ORDER).exchange(), 404, "ORDER_NOT_FOUND");
        assertProblem(mvc.get().uri("/api/v1/orders/not-a-uuid").exchange(), 400, "INVALID_PARAMETER");
    }

    @Test
    void frameworkErrorsAlsoCarryTheProblemExtensions() {
        MvcTestResult result = mvc.put().uri("/api/v1/orders/{id}", ORDER).exchange();

        assertProblem(result, 405, "METHOD_NOT_ALLOWED");
    }

    private MvcTestResult post(String key, String body) {
        return mvc.post()
                .uri("/api/v1/orders")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private static void assertProblem(MvcTestResult result, int status, String code) {
        assertThat(result).hasStatus(status).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("urn:saga-commerce:problem:" + code.toLowerCase().replace('_', '-'));
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status);
        assertThat(result).bodyJson().hasPath("$.title").hasPath("$.instance").hasPath("$.timestamp");
    }
}
