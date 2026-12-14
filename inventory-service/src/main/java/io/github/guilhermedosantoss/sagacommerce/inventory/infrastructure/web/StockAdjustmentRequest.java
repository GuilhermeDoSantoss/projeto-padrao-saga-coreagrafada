package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/products/{id}/stock/adjustments}: a signed change of the available balance. */
@Schema(description = "Manual correction of the available balance; reserved and sold units never change")
record StockAdjustmentRequest(
        @Schema(example = "5", description = "Units to add (positive) or remove (negative); never zero")
        @NotNull
        @Min(-1_000_000)
        @Max(1_000_000)
        Integer delta,

        @Schema(example = "Restock from supplier", maxLength = 200) @NotBlank @Size(max = 200)
        String reason) {}
