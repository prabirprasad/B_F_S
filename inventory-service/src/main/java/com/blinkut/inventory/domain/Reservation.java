package com.blinkut.inventory.domain;

import java.time.Instant;
import java.util.UUID;

public record Reservation(
        UUID id,
        String storeId,
        String productId,
        String userId,
        int qty,
        ReservationStatus status,
        String orderId,
        String releaseReason,
        Instant expiresAt
) {
    public boolean isOpen() {
        return status == ReservationStatus.ACTIVE || status == ReservationStatus.HELD;
    }
}
