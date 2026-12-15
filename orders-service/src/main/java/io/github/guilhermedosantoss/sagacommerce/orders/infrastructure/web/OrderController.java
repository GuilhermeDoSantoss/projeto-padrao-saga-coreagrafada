package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.orders.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.GetOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderCommand;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderResult;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST adapter: maps HTTP to use cases; no business rule lives here. */
@RestController
@RequestMapping(path = OrderController.BASE_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Orders", description = "Order intake and status. Processing is asynchronous (choreographed saga).")
class OrderController {

    static final String BASE_PATH = "/api/v1/orders";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final PlaceOrderUseCase placeOrder;
    private final GetOrderUseCase getOrder;
    private final SagaStepObserver steps;

    OrderController(PlaceOrderUseCase placeOrder, GetOrderUseCase getOrder, SagaStepObserver steps) {
        this.placeOrder = placeOrder;
        this.getOrder = getOrder;
        this.steps = steps;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Place an order",
            description = "Persists the order as PENDING together with its orders.created event (transactional "
                    + "outbox) and returns 201 without waiting for the saga. 201 means \"accepted and stored "
                    + "locally\", not \"confirmed\": poll GET /api/v1/orders/{orderId} until CONFIRMED or "
                    + "CANCELLED. Repeating a request with the same Idempotency-Key and payload returns the original "
                    + "response with Idempotent-Replayed: true; the same key with another payload returns 409.")
    @ApiResponse(
            responseCode = "201",
            description = "Order accepted (or replayed)",
            headers = {
                @Header(name = "Location", description = "URI of the order"),
                @Header(name = IDEMPOTENT_REPLAYED, description = "true when this response replays an earlier request")
            })
    @ApiResponse(
            responseCode = "400",
            description = "Invalid body or Idempotency-Key",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Idempotency-Key reused with a different payload",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Database unavailable; safe to retry with the same key",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<CreateOrderResponse> placeOrder(
            @Parameter(
                            in = ParameterIn.HEADER,
                            required = true,
                            example = "7f6c2a9e-demo-0001",
                            description = "Client-generated key, 8-128 chars [A-Za-z0-9_-]; reuse it when retrying")
                    @RequestHeader(IDEMPOTENCY_KEY)
                    String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest body) {
        // the saga starts here: the outbox row written by this step carries the request's trace context (ADR-010)
        PlaceOrderResult result = steps.observe(
                "order.create",
                Map.of(),
                () -> placeOrder.execute(new PlaceOrderCommand(
                        new IdempotencyKey(idempotencyKey),
                        new CustomerId(body.customerId()),
                        new ProductId(UUID.fromString(body.productId())),
                        new Quantity(body.quantity()),
                        PaymentType.parse(body.paymentType()))),
                placed -> placed.replayed() ? "REPLAYED" : "CREATED",
                placed -> Map.of("saga.order.id", placed.orderId().toString()));
        return ResponseEntity.status(HttpStatus.CREATED)
                // relative reference (RFC 9110 §10.2.2): never built from the client-controlled Host header
                .location(URI.create(BASE_PATH + "/" + result.orderId()))
                .header(IDEMPOTENT_REPLAYED, Boolean.toString(result.replayed()))
                .body(new CreateOrderResponse(
                        result.orderId().value(), result.status().name(), result.createdAt()));
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Get an order", description = "Returns the persisted state, which may be intermediate.")
    @ApiResponse(responseCode = "200", description = "Order found")
    @ApiResponse(
            responseCode = "400",
            description = "Malformed order id",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Order not found",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    OrderResponse getOrder(@PathVariable UUID orderId) {
        return OrderResponse.of(getOrder.execute(new OrderId(orderId)));
    }
}
