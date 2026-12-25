package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record ReservationView(
        @JsonProperty("reservation_id") String reservationId,
        @JsonProperty("store_id") String storeId,
        @JsonProperty("product_id") String productId,
        @JsonProperty("user_id") String userId,
        int qty,
        String status,
        @JsonProperty("order_id") String orderId,
        @JsonProperty("expires_at") Instant expiresAt
) {
}
