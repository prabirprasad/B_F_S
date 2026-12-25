package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record HoldReservationRequest(
        @JsonProperty("user_id") @NotBlank String userId,
        @JsonProperty("order_id") @NotBlank String orderId
) {
}
