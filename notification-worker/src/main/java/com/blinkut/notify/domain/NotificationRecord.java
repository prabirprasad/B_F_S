package com.blinkut.notify.domain;

import java.time.Instant;
import java.util.UUID;

public record NotificationRecord(
        UUID id,
        UUID eventId,
        String userId,
        String orderId,
        String reservationId,
        String channel,
        String template,
        String status,
        int attempts,
        String lastError,
        String sourceTopic,
        String payload,
        Instant createdAt,
        Instant sentAt
) {
    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String DEAD = "DEAD";
}
