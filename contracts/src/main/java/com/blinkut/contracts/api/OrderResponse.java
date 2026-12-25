package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record OrderResponse(
        String id,
        String status,
        @JsonProperty("reservation_id") String reservationId
) {
}
