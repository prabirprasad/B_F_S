package com.blinkut.catalog.consumer;

import com.blinkut.catalog.metrics.CatalogMetrics;
import com.blinkut.catalog.service.CatalogProjector;
import com.blinkut.contracts.event.EventEnvelope;
import io.micrometer.core.instrument.Timer;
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
    private final CatalogMetrics metrics;

    public InventoryEventConsumer(ObjectMapper objectMapper, CatalogProjector projector, CatalogMetrics metrics) {
        this.objectMapper = objectMapper;
        this.projector = projector;
        this.metrics = metrics;
    }

    @KafkaListener(id = "catalog-inventory", topics = "${blinkut.catalog.inventory-topic:inventory.events.v1}")
    public void onMessage(ConsumerRecord<String, String> record) {
        Timer.Sample sample = metrics.startConsume();
        EventEnvelope event = null;
        try {
            event = objectMapper.readValue(record.value(), EventEnvelope.class);
            if (event.correlationId() != null) {
                MDC.put(CorrelationIds.MDC_KEY, event.correlationId());
            }
            projector.apply(event);
        } catch (Exception ex) {
            metrics.consumeFailed();
            projector.markUnhealthy();
            log.error("Failed to project inventory event key={} offset={}", record.key(), record.offset(), ex);
            throw new IllegalStateException("Catalog projection failed", ex);
        } finally {
            metrics.recordConsume(sample);
            MDC.remove(CorrelationIds.MDC_KEY);
        }
    }
}
