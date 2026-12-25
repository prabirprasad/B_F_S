package com.blinkut.contracts.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String correlationId,
        String causationId,
        String aggregateType,
        String aggregateId,
        long aggregateVersion,
        String partitionKey,
        Map<String, Object> payload
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
