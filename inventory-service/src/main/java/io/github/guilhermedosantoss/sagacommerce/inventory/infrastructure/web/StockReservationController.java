package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import static io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web.ProblemResponses.PROBLEM_JSON;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CatalogQueries;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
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

/** Operational read of reservation decisions; reservations are only created from {@code orders.created}. */
@RestController
@RequestMapping(path = "/api/v1/stock-reservations", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Stock reservations", description = "Operational reads of the reservation decision of an order")
class StockReservationController {

    private final CatalogQueries queries;

    StockReservationController(CatalogQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    @Operation(summary = "Get the reservation decision of an order")
    @ApiResponse(responseCode = "200", description = "Decision found")
    @ApiResponse(
            responseCode = "400",
            description = "Missing or malformed orderId",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No decision for this order (not consumed yet, or unknown order)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ReservationResponse byOrder(@RequestParam UUID orderId) {
        return ReservationResponse.of(queries.reservationOf(new OrderId(orderId)));
    }
}
