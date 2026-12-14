package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code POST /api/v1/orders}. There is deliberately no price field: Inventory owns prices
 * (master prompt §2.6), and unknown JSON fields are rejected.
 */
@Schema(description = "Order request: one product per order in v1")
record CreateOrderRequest(
        @Schema(example = "demo-customer-001", description = "Demonstration customer id (no authentication in v1)")
        @NotNull
        @Pattern(regexp = "[A-Za-z0-9._-]{3,64}", message = "must match [A-Za-z0-9._-]{3,64}")
        String customerId,

        @Schema(example = "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33", description = "Inventory product id (UUID)")
        @NotNull
        @Pattern(regexp = UUID_REGEX, message = "must be a UUID")
        String productId,

        @Schema(example = "2", minimum = "1", maximum = "100") @NotNull @Min(1) @Max(100)
        Integer quantity,

        @Schema(
                example = "PIX",
                allowableValues = {"PIX", "CREDIT_CARD"})
        @NotNull
        @Pattern(regexp = "PIX|CREDIT_CARD", message = "must be PIX or CREDIT_CARD")
        String paymentType) {

    static final String UUID_REGEX = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
}
