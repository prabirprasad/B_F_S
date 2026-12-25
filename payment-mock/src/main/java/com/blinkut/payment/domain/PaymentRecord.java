package com.blinkut.payment.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentRecord(
        UUID id,
        UUID orderId,
        int amount,
        String status,
        int webhookAttempts,
        Instant nextWebhookAt,
        String correlationId
) {
    public static final String CREATED = "CREATED";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String REFUNDED = "REFUNDED";
}
