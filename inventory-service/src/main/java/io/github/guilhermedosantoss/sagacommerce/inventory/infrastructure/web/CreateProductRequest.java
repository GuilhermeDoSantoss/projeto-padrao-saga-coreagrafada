package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/products}. Prices are integer cents of BRL (never floating point). */
@Schema(description = "New catalog entry and its initial available balance")
record CreateProductRequest(
        @Schema(example = "Mechanical keyboard", maxLength = 120) @NotBlank @Size(max = 120)
        String name,

        @Schema(example = "12990", description = "Unit price in BRL cents", minimum = "1")
        @NotNull
        @Min(1)
        @Max(100_000_000)
        Long unitPriceCents,

        @Schema(example = "10", minimum = "0") @NotNull @Min(0) @Max(1_000_000)
        Integer initialQuantity) {}
