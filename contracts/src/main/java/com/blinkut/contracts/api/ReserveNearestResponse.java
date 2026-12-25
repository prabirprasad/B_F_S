package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record ReserveNearestResponse(
        @JsonProperty("reservation_id") String reservationId,
        @JsonProperty("expires_at") Instant expiresAt,
        @JsonProperty("store_id") String storeId,
        @JsonProperty("distance_km") double distanceKm
) {
}
