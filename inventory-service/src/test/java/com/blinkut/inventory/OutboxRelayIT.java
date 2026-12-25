package com.blinkut.inventory;

import com.blinkut.contracts.api.EvalSetupResponse;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.inventory.jdbc.InventoryRepository;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class OutboxRelayIT {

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
        registry.add("blinkut.inventory.eval-enabled", () -> "true");
        registry.add("blinkut.inventory.outbox-relay-enabled", () -> "true");
        registry.add("blinkut.inventory.outbox-relay-interval-ms", () -> "100");
        registry.add("blinkut.inventory.internal-token", () -> "test-internal-token");
        registry.add("blinkut.inventory.token-secret", () -> "test-secret-value-32-bytes-min");
        registry.add("blinkut.inventory.sweeper-interval-ms", () -> "60000");
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    InventoryRepository repository;

    @Test
    void reservePublishesInventoryEventAndClearsOutbox() {
        ResponseEntity<EvalSetupResponse> setup = rest.postForEntity(
                "/api/eval/setup",
                Map.of("store_id", "store-k", "product_id", "sku-k", "stock", 2, "users", 1),
                EvalSetupResponse.class
        );
        assertThat(setup.getStatusCode()).isEqualTo(HttpStatus.OK);
        String token = setup.getBody().users().get(0).token();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        ResponseEntity<Map> reserved = rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("store_id", "store-k", "product_id", "sku-k", "qty", 1), headers),
                Map.class
        );
        assertThat(reserved.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(repository.unpublishedOutboxCount()).isZero()
        );

        List<ConsumerRecord<String, String>> records = pollInventoryEvents();
        assertThat(records).isNotEmpty();
        assertThat(records).anyMatch(record ->
                record.key().equals("store-k:sku-k")
                        && record.value().contains(EventTypes.STOCK_ADJUSTED)
        );
        assertThat(records).anyMatch(record ->
                record.key().equals("store-k:sku-k")
                        && record.value().contains(EventTypes.RESERVATION_CREATED)
        );
    }

    private List<ConsumerRecord<String, String>> pollInventoryEvents() {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(EventTypes.INVENTORY_TOPIC));
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline && collected.size() < 2) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                records.forEach(collected::add);
            }
        }
        return collected;
    }
}
