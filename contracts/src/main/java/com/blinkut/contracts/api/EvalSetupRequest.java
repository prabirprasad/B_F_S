package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record EvalSetupRequest(
        @JsonProperty("store_id") @NotBlank String storeId,
        @JsonProperty("product_id") @NotBlank String productId,
        @NotNull @Min(0) Integer stock,
        @NotNull @Min(1) @Max(10_000) Integer users
) {
}
