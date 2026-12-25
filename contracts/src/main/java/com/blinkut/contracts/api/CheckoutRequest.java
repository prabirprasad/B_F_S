package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record CheckoutRequest(@JsonProperty("reservation_id") @NotBlank String reservationId) {
}
