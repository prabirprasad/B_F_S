package com.blinkut.inventory.service;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.inventory.jdbc.InventoryRepository;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component
public class OutboxWriter {

    private final InventoryRepository repository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(InventoryRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public void write(
            String eventType,
            String aggregateType,
            String aggregateId,
            long aggregateVersion,
            String partitionKey,
            Map<String, Object> payload
    ) {
        UUID eventId = UUID.randomUUID();
        String correlationId = MDC.get(CorrelationIds.MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = eventId.toString();
        }
        EventEnvelope envelope = new EventEnvelope(
                eventId,
                eventType,
                EventEnvelope.CURRENT_SCHEMA_VERSION,
                Instant.now(),
                correlationId,
                correlationId,
                aggregateType,
                aggregateId,
                aggregateVersion,
                partitionKey,
                payload
        );
        try {
            repository.insertOutbox(eventId, eventType, partitionKey, objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize outbox event", ex);
        }
    }
}
