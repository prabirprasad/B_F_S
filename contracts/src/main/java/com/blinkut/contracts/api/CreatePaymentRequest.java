package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CreatePaymentRequest(
        @JsonProperty("order_id") @NotBlank String orderId,
        @Min(1) int amount
) {
}
