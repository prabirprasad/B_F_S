package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ReserveNearestRequest(
        @JsonProperty("product_id") @NotBlank String productId,
        @Min(1) @Max(10) Integer qty,
        @NotNull Double lat,
        @NotNull Double lng
) {
    public int quantityOrDefault() {
        return qty == null ? 1 : qty;
    }
}
