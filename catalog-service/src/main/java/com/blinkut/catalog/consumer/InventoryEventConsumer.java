package com.blinkut.catalog.consumer;

import com.blinkut.catalog.service.CatalogProjector;
import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class InventoryEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(InventoryEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final CatalogProjector projector;

    public InventoryEventConsumer(ObjectMapper objectMapper, CatalogProjector projector) {
        this.objectMapper = objectMapper;
        this.projector = projector;
    }

    @KafkaListener(id = "catalog-inventory", topics = "${blinkut.catalog.inventory-topic:inventory.events.v1}")
    public void onMessage(ConsumerRecord<String, String> record) {
        EventEnvelope event = null;
        try {
            event = objectMapper.readValue(record.value(), EventEnvelope.class);
            if (event.correlationId() != null) {
                MDC.put(CorrelationIds.MDC_KEY, event.correlationId());
            }
            projector.apply(event);
        } catch (Exception ex) {
            projector.markUnhealthy();
            log.error("Failed to project inventory event key={} offset={}", record.key(), record.offset(), ex);
            throw new IllegalStateException("Catalog projection failed", ex);
        } finally {
            MDC.remove(CorrelationIds.MDC_KEY);
        }
    }
}
