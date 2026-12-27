package com.blinkut.gateway;

import com.blinkut.platform.auth.AccessTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class GatewayApiIT {

    private static final String TOKEN_SECRET = "test-secret-value-32-bytes-min";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379);

    static HttpServer inventoryServer;
    static HttpServer checkoutServer;
    static HttpServer catalogServer;
    static final AtomicInteger INVENTORY_RESERVES = new AtomicInteger();
    static volatile boolean inventoryDown;
    static final AtomicReference<byte[]> WEBHOOK_BODY = new AtomicReference<>();
    static final AtomicReference<String> WEBHOOK_SIGNATURE = new AtomicReference<>();
    static final AtomicReference<String> CHECKOUT_IDEMPOTENCY = new AtomicReference<>();

    static {
        try {
            startStubs();
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("blinkut.gateway.token-secret", () -> TOKEN_SECRET);
        registry.add("blinkut.gateway.eval-enabled", () -> "false");
        registry.add("blinkut.gateway.inventory-base-url", () -> "http://localhost:" + inventoryServer.getAddress().getPort());
        registry.add("blinkut.gateway.checkout-base-url", () -> "http://localhost:" + checkoutServer.getAddress().getPort());
        registry.add("blinkut.gateway.catalog-base-url", () -> "http://localhost:" + catalogServer.getAddress().getPort());
        registry.add("blinkut.gateway.user-rate-limit-per-second", () -> "100");
        registry.add("blinkut.gateway.catalog-user-rate-limit-per-second", () -> "2");
        registry.add("blinkut.gateway.ip-rate-limit-per-second", () -> "1000");
        registry.add("blinkut.gateway.waiting-room-admit-per-second", () -> "1");
        registry.add("blinkut.gateway.outbox-poll-ms", () -> "60000");
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void allowsAnonymousCatalogueRead() {
        ResponseEntity<Map> response = rest.exchange(
                "/api/stores/store-1/products",
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("products");
    }

    @Test
    void proxiesCatalogAndRateLimits() {
        String token = token("catalog-user");
        ResponseEntity<String> first = rest.exchange(
                "/api/stores/store-1/products",
                HttpMethod.GET,
                new HttpEntity<>(bearer(token)),
                String.class
        );
        ResponseEntity<String> second = rest.exchange(
                "/api/stores/store-1/products",
                HttpMethod.GET,
                new HttpEntity<>(bearer(token)),
                String.class
        );
        ResponseEntity<String> third = rest.exchange(
                "/api/stores/store-1/products",
                HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()),
                String.class
        );
        ResponseEntity<String> fourth = rest.exchange(
                "/api/stores/store-1/products",
                HttpMethod.GET,
                new HttpEntity<>(bearer(token)),
                String.class
        );
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fourth.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(fourth.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
    }

    @Test
    void waitingRoomAdmitsOneReservePerSecond() {
        INVENTORY_RESERVES.set(0);
        String productId = "sku-wait-" + UUID.randomUUID();
        ResponseEntity<String> first = reserve(token("wait-user-a"), "store-w", productId);
        ResponseEntity<Map> second = reserveRaw(token("wait-user-b"), "store-w", productId);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(second.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertThat(INVENTORY_RESERVES.get()).isEqualTo(1);
    }

    @Test
    void soldOutHintShortCircuitsReserve() throws Exception {
        INVENTORY_RESERVES.set(0);
        redis.opsForValue().set(
                "catalog:store:store-sold:products",
                objectMapper.writeValueAsString(Map.of(
                        "store_id", "store-sold",
                        "products", java.util.List.of(Map.of(
                                "product_id", "sku-sold",
                                "name", "sku-sold",
                                "price", 19900,
                                "available", 0,
                                "stock_status", "FRESH"
                        ))
                ))
        );
        ResponseEntity<Map> response = reserveRaw(token("sold-user"), "store-sold", "sku-sold");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).containsEntry("code", "SOLD_OUT");
        assertThat(INVENTORY_RESERVES.get()).isZero();
    }

    @Test
    void forwardsCheckoutIdempotencyKeyAndWebhookBytes() {
        HttpHeaders checkoutHeaders = bearer(token("checkout-user"));
        checkoutHeaders.set("Idempotency-Key", "idem-123");
        ResponseEntity<String> checkout = rest.exchange(
                "/api/checkout",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reservation_id", UUID.randomUUID().toString()), checkoutHeaders),
                String.class
        );
        assertThat(checkout.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(CHECKOUT_IDEMPOTENCY.get()).isEqualTo("idem-123");

        byte[] body = "{\"payment_id\":\"p1\",\"order_id\":\"o1\",\"status\":\"SUCCEEDED\"}".getBytes(StandardCharsets.UTF_8);
        HttpHeaders webhookHeaders = new HttpHeaders();
        webhookHeaders.setContentType(MediaType.APPLICATION_JSON);
        webhookHeaders.set("X-Signature", "t=1,v1=abc");
        ResponseEntity<Void> webhook = rest.exchange(
                "/api/payments/webhook",
                HttpMethod.POST,
                new HttpEntity<>(body, webhookHeaders),
                Void.class
        );
        assertThat(webhook.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(WEBHOOK_BODY.get()).isEqualTo(body);
        assertThat(WEBHOOK_SIGNATURE.get()).isEqualTo("t=1,v1=abc");
    }

    @Test
    void evalSetupIsHiddenWhenDisabled() {
        ResponseEntity<Map> response = rest.exchange(
                "/api/eval/setup",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("store_id", "s", "product_id", "p", "stock", 1, "users", 1), jsonHeaders()),
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void catalogStillWorksWhenInventoryIsDown() {
        inventoryDown = true;
        try {
            ResponseEntity<String> catalog = rest.exchange(
                    "/api/stores/store-1/products",
                    HttpMethod.GET,
                    new HttpEntity<>(bearer(token("catalog-down-user"))),
                    String.class
            );
            assertThat(catalog.getStatusCode()).isEqualTo(HttpStatus.OK);

            ResponseEntity<Map> reserve = reserveRaw(token("reserve-down-user"), "store-down", "sku-down");
            assertThat(reserve.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        } finally {
            inventoryDown = false;
        }
    }

    private ResponseEntity<String> reserve(String token, String storeId, String productId) {
        return rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("store_id", storeId, "product_id", productId, "qty", 1), bearer(token)),
                String.class
        );
    }

    private ResponseEntity<Map> reserveRaw(String token, String storeId, String productId) {
        return rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("store_id", storeId, "product_id", productId, "qty", 1), bearer(token)),
                Map.class
        );
    }

    private static String token(String userId) {
        return new AccessTokenService(TOKEN_SECRET, 3600, Clock.systemUTC()).issue(userId);
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = jsonHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    static void startStubs() throws IOException {
        startInventory();
        checkoutServer = HttpServer.create(new InetSocketAddress(0), 0);
        checkoutServer.createContext("/internal/outbox", exchange -> write(exchange, 200, "{\"unpublished\":0}"));
        checkoutServer.createContext("/api/checkout", exchange -> {
            CHECKOUT_IDEMPOTENCY.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            write(exchange, 201, "{\"id\":\"order-1\",\"status\":\"PENDING_PAYMENT\",\"reservation_id\":\"r1\"}");
        });
        checkoutServer.createContext("/api/payments/webhook", exchange -> {
            WEBHOOK_BODY.set(exchange.getRequestBody().readAllBytes());
            WEBHOOK_SIGNATURE.set(exchange.getRequestHeaders().getFirst("X-Signature"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        checkoutServer.start();

        catalogServer = HttpServer.create(new InetSocketAddress(0), 0);
        catalogServer.createContext("/api/stores", exchange -> write(
                exchange,
                200,
                "{\"store_id\":\"store-1\",\"products\":[]}"
        ));
        catalogServer.start();
    }

    static void startInventory() throws IOException {
        inventoryServer = HttpServer.create(new InetSocketAddress(0), 0);
        inventoryServer.createContext("/internal/outbox", exchange -> write(exchange, 200, "{\"unpublished\":0}"));
        inventoryServer.createContext("/api/cart/reserve", exchange -> {
            if (inventoryDown) {
                exchange.close();
                return;
            }
            INVENTORY_RESERVES.incrementAndGet();
            write(exchange, 201, "{\"reservation_id\":\"" + UUID.randomUUID() + "\",\"expires_at\":\"2026-12-25T15:00:00Z\"}");
        });
        inventoryServer.start();
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
