package com.blinkut.checkout.service;

import com.blinkut.checkout.config.CheckoutProperties;
import com.blinkut.checkout.domain.OutboxRecord;
import com.blinkut.contracts.event.EventTypes;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(prefix = "blinkut.checkout", name = "outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final CheckoutProperties properties;

    public OutboxPublisher(
            @Qualifier("checkoutKafkaTemplate") KafkaTemplate<String, String> kafkaTemplate,
            CheckoutProperties properties
    ) {
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    public void publish(OutboxRecord record) {
        ProducerRecord<String, String> producerRecord = new ProducerRecord<>(
                properties.ordersTopic(),
                record.partitionKey(),
                record.payload()
        );
        producerRecord.headers().add("eventType", record.eventType().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("eventId", record.eventId().toString().getBytes(StandardCharsets.UTF_8));
        producerRecord.headers().add("topic", EventTypes.CHECKOUT_TOPIC.getBytes(StandardCharsets.UTF_8));
        try {
            kafkaTemplate.send(producerRecord).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish outbox event " + record.eventId(), ex);
        }
    }
}
