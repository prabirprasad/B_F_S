package com.blinkut.inventory.service;

import com.blinkut.contracts.event.EventTypes;
import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.domain.OutboxRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(prefix = "blinkut.inventory", name = "outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final InventoryProperties properties;

    public OutboxPublisher(
            @Qualifier("inventoryKafkaTemplate") KafkaTemplate<String, String> kafkaTemplate,
            InventoryProperties properties
    ) {
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    public void publish(OutboxRecord record) {
        ProducerRecord<String, String> producerRecord = new ProducerRecord<>(
                properties.inventoryTopic(),
                record.partitionKey(),
                record.payload()
        );
        producerRecord.headers().add("eventType", record.eventType().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("eventId", record.eventId().toString().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("topic", EventTypes.INVENTORY_TOPIC.getBytes(StandardCharsets.UTF_8));
        try {
            kafkaTemplate.send(producerRecord).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish outbox event " + record.eventId(), ex);
        }
    }
}
