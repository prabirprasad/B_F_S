package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record ReserveResponse(
        @JsonProperty("reservation_id") String reservationId,
        @JsonProperty("expires_at") Instant expiresAt
) {
}
