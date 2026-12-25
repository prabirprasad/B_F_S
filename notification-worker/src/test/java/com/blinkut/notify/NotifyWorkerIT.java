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
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
class NotifyWorkerIT {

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
        registry.add("blinkut.notify.max-attempts", () -> "5");
        registry.add("blinkut.notify.retry-sweep-ms", () -> "60000");
    }

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    NotifyRepository repository;

    @Autowired
    TestRestTemplate rest;

    @Test
    void sendsOnceForDuplicateOrderConfirmedEvents() throws Exception {
        UUID eventId = UUID.randomUUID();
        String payload = envelope(eventId, EventTypes.ORDER_CONFIRMED, Map.of(
                "orderId", UUID.randomUUID().toString(),
                "userId", "user-notify-1",
                "reservationId", UUID.randomUUID().toString(),
                "paymentId", UUID.randomUUID().toString(),
                "status", "CONFIRMED"
        ));
        publish(EventTypes.CHECKOUT_TOPIC, payload);
        publish(EventTypes.CHECKOUT_TOPIC, payload);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(repository.findByEventId(eventId)).isPresent()
        );
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(repository.findByEventId(eventId).orElseThrow().status())
                        .isEqualTo(NotificationRecord.SENT)
        );
        assertThat(repository.countSentByEventId(eventId)).isEqualTo(1);
        assertThat(repository.alreadyProcessed(eventId)).isTrue();
    }

    @Test
    void internalListRequiresToken() {
        ResponseEntity<Map> unauthorized = rest.exchange(
                "/internal/notifications",
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                Map.class
        );
        assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Token", "test-internal-token");
        ResponseEntity<Map> authorized = rest.exchange(
                "/internal/notifications",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(authorized.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(authorized.getBody()).containsKeys("sent", "dead", "failed", "pending");
    }

    private void publish(String topic, String payload) {
        Map<String, Object> props = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        );
        KafkaTemplate<String, String> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
        template.send(topic, "order-key", payload).join();
        template.destroy();
    }

    private String envelope(UUID eventId, String type, Map<String, Object> payload) throws Exception {
        EventEnvelope envelope = new EventEnvelope(
                eventId,
                type,
                1,
                Instant.now(),
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                "order",
                String.valueOf(payload.get("orderId")),
                2,
                String.valueOf(payload.get("orderId")),
                payload
        );
        return objectMapper.writeValueAsString(envelope);
    }
}
