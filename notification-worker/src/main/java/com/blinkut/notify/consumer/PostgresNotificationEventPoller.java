package com.blinkut.notify.consumer;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.notify.metrics.NotifyMetrics;
import com.blinkut.notify.service.NotificationProcessor;
import com.blinkut.platform.events.PostgresEventBus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "blinkut.transport", havingValue = "postgres")
public class PostgresNotificationEventPoller {
    private final PostgresEventBus bus;
    private final ObjectMapper mapper;
    private final NotificationProcessor processor;
    private final NotifyMetrics metrics;

    public PostgresNotificationEventPoller(PostgresEventBus bus, ObjectMapper mapper,
                                           NotificationProcessor processor, NotifyMetrics metrics) {
        this.bus = bus; this.mapper = mapper; this.processor = processor; this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${EVENT_POLL_INTERVAL_MS:250}")
    public void poll() {
        for (PostgresEventBus.QueuedEvent message : bus.claim("notification-worker", 50)) {
            var sample = metrics.startConsume();
            try {
                EventEnvelope event = mapper.readValue(message.payload(), EventEnvelope.class);
                processor.process(event, message.topic(), message.payload());
                bus.acknowledge(message.id());
            } catch (Exception ex) {
                metrics.consumeFailed();
                bus.retry(message.id(), message.attempts(), ex.getMessage());
            } finally {
                metrics.recordConsume(sample);
            }
        }
    }
}
