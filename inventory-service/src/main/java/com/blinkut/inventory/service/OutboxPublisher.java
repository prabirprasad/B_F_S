package com.blinkut.inventory.service;

import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.domain.OutboxRecord;
import com.blinkut.platform.events.PostgresEventBus;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(prefix = "blinkut.inventory", name = "outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {
    private final ObjectProvider<KafkaTemplate<String, String>> kafkaProvider;
    private final InventoryProperties properties;
    private final PostgresEventBus eventBus;
    private final String transport;

    public OutboxPublisher(@Qualifier("inventoryKafkaTemplate") ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
                           InventoryProperties properties, PostgresEventBus eventBus,
                           @Value("${BLINKUT_TRANSPORT:kafka}") String transport) {
        this.kafkaProvider = kafkaProvider;
        this.properties = properties;
        this.eventBus = eventBus;
        this.transport = transport;
    }

    public void publish(OutboxRecord record) {
        if ("postgres".equalsIgnoreCase(transport)) {
            eventBus.publishInventory(record.eventId(), record.eventType(), record.partitionKey(), record.payload());
            return;
        }
        ProducerRecord<String, String> producerRecord = new ProducerRecord<>(
                properties.inventoryTopic(), record.partitionKey(), record.payload());
        producerRecord.headers().add("eventType", record.eventType().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("eventId", record.eventId().toString().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("topic", "inventory.events.v1".getBytes(StandardCharsets.UTF_8));
        try {
            kafkaProvider.getObject().send(producerRecord).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish outbox event " + record.eventId(), ex);
        }
    }
}
