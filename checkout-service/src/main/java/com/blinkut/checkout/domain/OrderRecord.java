package com.blinkut.checkout.domain;

import java.time.Instant;
import java.util.UUID;

public record OrderRecord(
        UUID id,
        String userId,
        UUID reservationId,
        String storeId,
        String productId,
        int qty,
        int amount,
        String status,
        String paymentId,
        String failureReason,
        long version,
        Instant paymentDeadline
) {
    public static final String PENDING = "PENDING_PAYMENT";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String FAILED = "FAILED";
}
