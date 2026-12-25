package com.blinkut.checkout.domain;

import java.util.UUID;

public record OutboxRecord(long id, UUID eventId, String eventType, String partitionKey, String payload) {
}
