package com.blinkut.notify.service;

import com.blinkut.contracts.event.EventTypes;
import com.blinkut.notify.config.NotifyProperties;
import com.blinkut.notify.domain.NotificationRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
public class DlqPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final NotifyProperties properties;

    public DlqPublisher(KafkaTemplate<String, String> kafkaTemplate, NotifyProperties properties) {
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    public void publish(NotificationRecord notification) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                properties.dlqTopic(),
                notification.eventId().toString(),
                notification.payload()
        );
        record.headers().add("eventId", notification.eventId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("topic", EventTypes.NOTIFY_DLQ_TOPIC.getBytes(StandardCharsets.UTF_8));
        record.headers().add("template", notification.template().getBytes(StandardCharsets.UTF_8));
        try {
            kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish notification DLQ event " + notification.eventId(), ex);
        }
    }
}
