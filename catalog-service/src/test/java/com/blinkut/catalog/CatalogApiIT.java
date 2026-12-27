package com.blinkut.catalog;

import com.blinkut.contracts.api.StoreProductsResponse;
import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.platform.auth.AccessTokenService;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class CatalogApiIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9-alpine")
            .withDatabaseName("blinkut")
            .withUsername("blinkut")
            .withPassword("blinkut");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("blinkut.catalog.token-secret", () -> "test-secret-value-32-bytes-min");
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void projectsInventoryEventAndServesCachedProducts() throws Exception {
        publishStock("store-cat", "sku-cat", 7, 1);

        String token = new AccessTokenService("test-secret-value-32-bytes-min", 3600, Clock.systemUTC()).issue("user-1");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            ResponseEntity<StoreProductsResponse> response = rest.exchange(
                    "/api/stores/store-cat/products",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    StoreProductsResponse.class
            );
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().products()).hasSize(1);
            assertThat(response.getBody().products().get(0).available()).isEqualTo(7);
            assertThat(response.getBody().products().get(0).price()).isEqualTo(19900);
        });
    }

    @Test
    void allowsAnonymousCatalogueRead() {
        ResponseEntity<StoreProductsResponse> response = rest.getForEntity(
                "/api/stores/store-cat/products",
                StoreProductsResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
    }

    private void publishStock(String storeId, String productId, int available, long version) throws Exception {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(),
                EventTypes.STOCK_ADJUSTED,
                1,
                Instant.now(),
                "corr-cat",
                "corr-cat",
                "stock_item",
                storeId + ":" + productId,
                version,
                storeId + ":" + productId,
                Map.of(
                        "storeId", storeId,
                        "productId", productId,
                        "available", available,
                        "reserved", 0,
                        "onHand", available,
                        "version", version,
                        "reason", "SEEDED"
                )
        );
        Map<String, Object> props = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        );
        KafkaTemplate<String, String> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
        template.send(EventTypes.INVENTORY_TOPIC, storeId + ":" + productId, objectMapper.writeValueAsString(envelope)).get();
        template.destroy();
    }
}
