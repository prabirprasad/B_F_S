package com.blinkut.payment;

import com.blinkut.contracts.api.PaymentResponse;
import com.blinkut.platform.auth.WebhookSignatures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class PaymentMockApiIT {

    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9-alpine")
            .withDatabaseName("blinkut")
            .withUsername("blinkut")
            .withPassword("blinkut");

    static HttpServer checkoutStub;
    static final AtomicReference<byte[]> LAST_BODY = new AtomicReference<>();
    static final AtomicReference<String> LAST_SIGNATURE = new AtomicReference<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("blinkut.payment.internal-token", () -> "test-internal-token");
        registry.add("blinkut.payment.webhook-secret", () -> WEBHOOK_SECRET);
        registry.add("blinkut.payment.checkout-webhook-url",
                () -> "http://localhost:" + checkoutStub.getAddress().getPort() + "/api/payments/webhook");
        registry.add("blinkut.payment.delay-ms", () -> "0");
        registry.add("blinkut.payment.fail-rate", () -> "0");
        registry.add("blinkut.payment.drop-rate", () -> "0");
        registry.add("blinkut.payment.duplicate-rate", () -> "0");
        registry.add("blinkut.payment.dispatcher-interval-ms", () -> "50");
    }

    static {
        try {
            startStub();
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    static void startStub() throws IOException {
        checkoutStub = HttpServer.create(new InetSocketAddress(0), 0);
        checkoutStub.createContext("/api/payments/webhook", exchange -> {
            LAST_BODY.set(exchange.getRequestBody().readAllBytes());
            LAST_SIGNATURE.set(exchange.getRequestHeaders().getFirst("X-Signature"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        checkoutStub.start();
    }

    @AfterAll
    static void stopStub() {
        if (checkoutStub != null) {
            checkoutStub.stop(0);
        }
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void createIsIdempotentAndDeliversSignedWebhook() throws Exception {
        String orderId = UUID.randomUUID().toString();
        PaymentResponse first = create(orderId);
        PaymentResponse retry = create(orderId);
        assertThat(first.id()).isEqualTo(retry.id());

        await().untilAsserted(() -> assertThat(LAST_BODY.get()).isNotNull());
        byte[] body = LAST_BODY.get();
        assertThat(WebhookSignatures.verify(
                WEBHOOK_SECRET,
                LAST_SIGNATURE.get(),
                body,
                300,
                Clock.systemUTC()
        )).isTrue();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("payment_id").asText()).isEqualTo(first.id());
        assertThat(json.get("order_id").asText()).isEqualTo(orderId);
        assertThat(json.get("status").asText()).isEqualTo("SUCCEEDED");
    }

    @Test
    void refundIsIdempotent() {
        PaymentResponse created = create(UUID.randomUUID().toString());
        PaymentResponse refunded = refund(created.id());
        PaymentResponse again = refund(created.id());
        assertThat(refunded.status()).isEqualTo("REFUNDED");
        assertThat(again.status()).isEqualTo("REFUNDED");
    }

    @Test
    void internalRoutesRequireToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> response = rest.exchange(
                "/internal/payments",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("order_id", UUID.randomUUID().toString(), "amount", 19900), headers),
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private PaymentResponse create(String orderId) {
        ResponseEntity<PaymentResponse> response = rest.exchange(
                "/internal/payments",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("order_id", orderId, "amount", 19900), internalHeaders()),
                PaymentResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private PaymentResponse refund(String paymentId) {
        ResponseEntity<PaymentResponse> response = rest.exchange(
                "/internal/payments/" + paymentId + "/refund",
                HttpMethod.POST,
                new HttpEntity<>(internalHeaders()),
                PaymentResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private static HttpHeaders internalHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Token", "test-internal-token");
        return headers;
    }
}
