package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentQueries;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Operational read of payments (blueprint §17.3). */
@RestController
@RequestMapping(path = "/api/v1/payments", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Payments", description = "Operational reads; payments are created only from inventory.reserved")
class PaymentController {

    private final PaymentQueries queries;

    PaymentController(PaymentQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    @Operation(summary = "Get the payment of an order, with its provider attempts")
    @ApiResponse(responseCode = "200", description = "Payment found")
    @ApiResponse(
            responseCode = "400",
            description = "Missing or malformed orderId",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No payment for this order",
            content =
                    @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class)))
    PaymentResponse byOrder(@RequestParam UUID orderId) {
        return PaymentResponse.of(queries.byOrder(new OrderId(orderId)));
    }
}
