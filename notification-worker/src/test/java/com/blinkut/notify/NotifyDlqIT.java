package com.blinkut.notify;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.notify.jdbc.NotifyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class NotifyDlqIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9-alpine")
            .withDatabaseName("blinkut")
            .withUsername("blinkut")
            .withPassword("blinkut");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("blinkut.notify.internal-token", () -> "test-internal-token");
        registry.add("blinkut.notify.max-attempts", () -> "2");
        registry.add("blinkut.notify.fail-send", () -> "true");
        registry.add("blinkut.notify.retry-sweep-ms", () -> "200");
    }

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    NotifyRepository repository;

    @Test
    void parksPoisonNotificationOnDeadLetterAfterMaxAttempts() throws Exception {
        UUID eventId = UUID.randomUUID();
        EventEnvelope envelope = new EventEnvelope(
                eventId,
                EventTypes.ORDER_FAILED,
                1,
                Instant.now(),
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                "order",
                "order-dlq",
                3,
                "order-dlq",
                Map.of(
                        "orderId", UUID.randomUUID().toString(),
                        "userId", "user-dlq",
                        "reservationId", UUID.randomUUID().toString(),
                        "reason", "PAYMENT_FAILED",
                        "status", "FAILED"
                )
        );
        Map<String, Object> props = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        );
        KafkaTemplate<String, String> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
        template.send(EventTypes.CHECKOUT_TOPIC, "order-dlq", objectMapper.writeValueAsString(envelope)).join();
        template.destroy();

        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            NotificationRecord record = repository.findByEventId(eventId).orElseThrow();
            assertThat(record.status()).isEqualTo(NotificationRecord.DEAD);
            assertThat(record.attempts()).isGreaterThanOrEqualTo(2);
        });
        assertThat(repository.alreadyProcessed(eventId)).isTrue();
    }
}
