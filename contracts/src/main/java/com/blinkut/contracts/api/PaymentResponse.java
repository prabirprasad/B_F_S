package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record PaymentResponse(
        String id,
        @JsonProperty("order_id") String orderId,
        String status
) {
}
