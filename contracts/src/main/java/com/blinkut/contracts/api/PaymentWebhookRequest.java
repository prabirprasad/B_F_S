package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record PaymentWebhookRequest(
        @JsonProperty("payment_id") String paymentId,
        @JsonProperty("order_id") String orderId,
        String status
) {
}
