package com.blinkut.catalog.consumer;

import com.blinkut.catalog.metrics.CatalogMetrics;
import com.blinkut.catalog.service.CatalogProjector;
import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.platform.events.PostgresEventBus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "BLINKUT_TRANSPORT", havingValue = "postgres")
public class PostgresInventoryEventPoller {
    private final PostgresEventBus bus;
    private final ObjectMapper mapper;
    private final CatalogProjector projector;
    private final CatalogMetrics metrics;

    public PostgresInventoryEventPoller(PostgresEventBus bus, ObjectMapper mapper,
                                        CatalogProjector projector, CatalogMetrics metrics) {
        this.bus = bus; this.mapper = mapper; this.projector = projector; this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${EVENT_POLL_INTERVAL_MS:250}")
    public void poll() {
        for (PostgresEventBus.QueuedEvent message : bus.claim("catalog-read-model", 50)) {
            var sample = metrics.startConsume();
            try {
                EventEnvelope event = mapper.readValue(message.payload(), EventEnvelope.class);
                projector.apply(event);
                bus.acknowledge(message.id());
            } catch (Exception ex) {
                metrics.consumeFailed();
                projector.markUnhealthy();
                bus.retry(message.id(), message.attempts(), ex.getMessage());
            } finally {
                metrics.recordConsume(sample);
            }
        }
    }
}
