package com.blinkut.notify.consumer;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.notify.metrics.NotifyMetrics;
import com.blinkut.notify.service.NotificationProcessor;
import com.blinkut.platform.correlation.CorrelationIds;
import io.micrometer.core.instrument.Timer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotifyEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotifyEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final NotificationProcessor processor;
    private final NotifyMetrics metrics;

    public NotifyEventConsumer(ObjectMapper objectMapper, NotificationProcessor processor, NotifyMetrics metrics) {
        this.objectMapper = objectMapper;
        this.processor = processor;
        this.metrics = metrics;
    }

    @KafkaListener(id = "notify-orders", topics = "${blinkut.notify.checkout-topic:checkout.orders.v1}")
    public void onOrder(ConsumerRecord<String, String> record) {
        handle(record);
    }

    @KafkaListener(id = "notify-inventory", topics = "${blinkut.notify.inventory-topic:inventory.events.v1}")
    public void onInventory(ConsumerRecord<String, String> record) {
        handle(record);
    }

    private void handle(ConsumerRecord<String, String> record) {
        Timer.Sample sample = metrics.startConsume();
        try {
            EventEnvelope event = objectMapper.readValue(record.value(), EventEnvelope.class);
            if (event.correlationId() != null) {
                MDC.put(CorrelationIds.MDC_KEY, event.correlationId());
            }
            processor.process(event, record.topic(), record.value());
        } catch (RuntimeException ex) {
            metrics.consumeFailed();
            log.error("Notification consume failed topic={} offset={}", record.topic(), record.offset(), ex);
            throw ex;
        } catch (Exception ex) {
            metrics.consumeFailed();
            log.error("Notification payload invalid topic={} offset={}", record.topic(), record.offset(), ex);
            throw new IllegalStateException("Notification consume failed", ex);
        } finally {
            metrics.recordConsume(sample);
            MDC.remove(CorrelationIds.MDC_KEY);
        }
    }
}
