package com.blinkut.notify.service;

import com.blinkut.notify.config.NotifyProperties;
import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.platform.events.PostgresEventBus;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
public class DlqPublisher {
    private final ObjectProvider<KafkaTemplate<String, String>> kafkaProvider;
    private final NotifyProperties properties;
    private final PostgresEventBus eventBus;
    private final String transport;

    public DlqPublisher(ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
                        NotifyProperties properties, PostgresEventBus eventBus,
                        @Value("${BLINKUT_TRANSPORT:kafka}") String transport) {
        this.kafkaProvider = kafkaProvider;
        this.properties = properties;
        this.eventBus = eventBus;
        this.transport = transport;
    }

    public void publish(NotificationRecord notification) {
        if ("postgres".equalsIgnoreCase(transport)) {
            eventBus.publishDlq(notification.eventId(), "NOTIFICATION_DEAD", notification.eventId().toString(),
                    notification.payload());
            return;
        }
        ProducerRecord<String, String> record = new ProducerRecord<>(
                properties.dlqTopic(), notification.eventId().toString(), notification.payload());
        record.headers().add("eventId", notification.eventId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("topic", "notify.dlq.v1".getBytes(StandardCharsets.UTF_8));
        record.headers().add("template", notification.template().getBytes(StandardCharsets.UTF_8));
        try {
            kafkaProvider.getObject().send(record).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish notification DLQ event " + notification.eventId(), ex);
        }
    }
}
