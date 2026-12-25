package com.blinkut.checkout;

import com.blinkut.contracts.api.OrderResponse;
import com.blinkut.platform.auth.AccessTokenService;
import com.blinkut.platform.auth.WebhookSignatures;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class CheckoutApiIT {

    private static final String TOKEN_SECRET = "test-secret-value-32-bytes-min";
    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";
    private static final String USER_ID = "user-checkout-1";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9-alpine")
            .withDatabaseName("blinkut")
            .withUsername("blinkut")
            .withPassword("blinkut");

    static HttpServer inventoryServer;
    static HttpServer paymentServer;
    static final ConcurrentHashMap<String, StubReservation> RESERVATIONS = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, String> PAYMENTS = new ConcurrentHashMap<>();
    static final AtomicInteger CONFIRM_CALLS = new AtomicInteger();
    static final AtomicInteger RELEASE_CALLS = new AtomicInteger();
    static final AtomicInteger REFUND_CALLS = new AtomicInteger();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("blinkut.checkout.token-secret", () -> TOKEN_SECRET);
        registry.add("blinkut.checkout.internal-token", () -> "test-internal-token");
        registry.add("blinkut.checkout.webhook-secret", () -> WEBHOOK_SECRET);
        registry.add("blinkut.checkout.inventory-base-url", () -> "http://localhost:" + inventoryServer.getAddress().getPort());
        registry.add("blinkut.checkout.payment-base-url", () -> "http://localhost:" + paymentServer.getAddress().getPort());
        registry.add("blinkut.checkout.outbox-relay-enabled", () -> "false");
        registry.add("blinkut.checkout.timeout-sweep-ms", () -> "200");
        registry.add("blinkut.checkout.payment-timeout-seconds", () -> "120");
    }

    static {
        try {
            startStubs();
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    static void startStubs() throws IOException {
        inventoryServer = HttpServer.create(new InetSocketAddress(0), 0);
        inventoryServer.createContext("/internal/reservations", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String[] parts = path.split("/");
            String reservationId = parts[3];
            StubReservation reservation = RESERVATIONS.get(reservationId);
            if (reservation == null) {
                write(exchange, 404, "{\"code\":\"NOT_FOUND\"}");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && parts.length == 4) {
                write(exchange, 200, reservation.json());
                return;
            }
            if (parts.length == 5 && "hold".equals(parts[4])) {
                reservation.status = "HELD";
                write(exchange, 200, reservation.json());
                return;
            }
            if (parts.length == 5 && "confirm".equals(parts[4])) {
                if ("RELEASED".equals(reservation.status)) {
                    write(exchange, 409, "{\"code\":\"RESERVATION_UNAVAILABLE\"}");
                    return;
                }
                reservation.status = "CONFIRMED";
                CONFIRM_CALLS.incrementAndGet();
                write(exchange, 200, reservation.json());
                return;
            }
            if (parts.length == 5 && "release".equals(parts[4])) {
                if (!"CONFIRMED".equals(reservation.status)) {
                    reservation.status = "RELEASED";
                    RELEASE_CALLS.incrementAndGet();
                }
                write(exchange, 200, reservation.json());
                return;
            }
            write(exchange, 404, "{}");
        });
        inventoryServer.start();

        paymentServer = HttpServer.create(new InetSocketAddress(0), 0);
        paymentServer.createContext("/internal/payments", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("POST".equals(exchange.getRequestMethod()) && "/internal/payments".equals(path)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String orderId = body.replaceAll(".*\"order_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
                String paymentId = PAYMENTS.computeIfAbsent(orderId, ignored -> UUID.randomUUID().toString());
                write(exchange, 200, "{\"id\":\"" + paymentId + "\",\"order_id\":\"" + orderId + "\",\"status\":\"CREATED\"}");
                return;
            }
            if (path.endsWith("/refund")) {
                REFUND_CALLS.incrementAndGet();
                String paymentId = path.split("/")[3];
                write(exchange, 200, "{\"id\":\"" + paymentId + "\",\"order_id\":\"" + UUID.randomUUID() + "\",\"status\":\"REFUNDED\"}");
                return;
            }
            write(exchange, 404, "{}");
        });
        paymentServer.start();
    }

    @AfterAll
    static void stopStubs() {
        if (inventoryServer != null) {
            inventoryServer.stop(0);
        }
        if (paymentServer != null) {
            paymentServer.stop(0);
        }
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetCounters() {
        CONFIRM_CALLS.set(0);
        RELEASE_CALLS.set(0);
        REFUND_CALLS.set(0);
    }

    @Test
    void checkoutIsIdempotentAndConfirmsOnSignedWebhook() throws Exception {
        String reservationId = seedReservation();
        String token = token();
        String key = UUID.randomUUID().toString();

        OrderResponse first = checkout(token, reservationId, key);
        OrderResponse retry = checkout(token, reservationId, key);
        assertThat(first.id()).isEqualTo(retry.id());
        assertThat(first.status()).isEqualTo("PENDING_PAYMENT");

        String paymentId = jdbc.queryForObject(
                "SELECT payment_id FROM checkout.orders WHERE id = ?::uuid",
                String.class,
                first.id()
        );
        postWebhook(paymentId, first.id(), "SUCCEEDED", true);

        ResponseEntity<OrderResponse> order = getOrder(token, first.id());
        assertThat(order.getBody()).isNotNull();
        assertThat(order.getBody().status()).isEqualTo("CONFIRMED");
        assertThat(CONFIRM_CALLS.get()).isEqualTo(1);

        postWebhook(paymentId, first.id(), "SUCCEEDED", true);
        assertThat(getOrder(token, first.id()).getBody().status()).isEqualTo("CONFIRMED");
        assertThat(CONFIRM_CALLS.get()).isEqualTo(1);
    }

    @Test
    void secondKeyForSameReservationIsRejected() {
        String reservationId = seedReservation();
        String token = token();
        checkout(token, reservationId, UUID.randomUUID().toString());

        ResponseEntity<Map> conflict = rest.exchange(
                "/api/checkout",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reservation_id", reservationId), checkoutHeaders(token, UUID.randomUUID().toString())),
                Map.class
        );
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void sameKeyForDifferentReservationIsRejected() {
        String firstReservation = seedReservation();
        String secondReservation = seedReservation();
        String token = token();
        String key = UUID.randomUUID().toString();
        checkout(token, firstReservation, key);

        ResponseEntity<Map> conflict = rest.exchange(
                "/api/checkout",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reservation_id", secondReservation), checkoutHeaders(token, key)),
                Map.class
        );
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void failedWebhookReleasesReservation() throws Exception {
        String reservationId = seedReservation();
        OrderResponse order = checkout(token(), reservationId, UUID.randomUUID().toString());
        String paymentId = paymentId(order.id());

        postWebhook(paymentId, order.id(), "FAILED", true);

        assertThat(getOrder(token(), order.id()).getBody().status()).isEqualTo("FAILED");
        assertThat(RELEASE_CALLS.get()).isGreaterThanOrEqualTo(1);
        assertThat(RESERVATIONS.get(reservationId).status).isEqualTo("RELEASED");
    }

    @Test
    void badSignatureIsRejected() throws Exception {
        String reservationId = seedReservation();
        OrderResponse order = checkout(token(), reservationId, UUID.randomUUID().toString());
        postWebhook(paymentId(order.id()), order.id(), "SUCCEEDED", false);
        assertThat(getOrder(token(), order.id()).getBody().status()).isEqualTo("PENDING_PAYMENT");
        assertThat(CONFIRM_CALLS.get()).isZero();
    }

    @Test
    void timeoutFailsPendingOrder() {
        String reservationId = seedReservation();
        OrderResponse order = checkout(token(), reservationId, UUID.randomUUID().toString());
        jdbc.update("UPDATE checkout.orders SET payment_deadline = now() - interval '1 second' WHERE id = ?::uuid", order.id());

        await().untilAsserted(() ->
                assertThat(getOrder(token(), order.id()).getBody().status()).isEqualTo("FAILED")
        );
        assertThat(RESERVATIONS.get(reservationId).status).isEqualTo("RELEASED");
    }

    @Test
    void lateSuccessRefundsWithoutConfirming() throws Exception {
        String reservationId = seedReservation();
        OrderResponse order = checkout(token(), reservationId, UUID.randomUUID().toString());
        String paymentId = paymentId(order.id());
        postWebhook(paymentId, order.id(), "FAILED", true);

        postWebhook(paymentId, order.id(), "SUCCEEDED", true);

        assertThat(getOrder(token(), order.id()).getBody().status()).isEqualTo("FAILED");
        assertThat(CONFIRM_CALLS.get()).isZero();
        assertThat(REFUND_CALLS.get()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void checkoutRequiresBearerToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        ResponseEntity<Map> response = rest.exchange(
                "/api/checkout",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reservation_id", UUID.randomUUID().toString()), headers),
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private String seedReservation() {
        String reservationId = UUID.randomUUID().toString();
        RESERVATIONS.put(reservationId, new StubReservation(reservationId, USER_ID));
        return reservationId;
    }

    private OrderResponse checkout(String token, String reservationId, String key) {
        ResponseEntity<OrderResponse> response = rest.exchange(
                "/api/checkout",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reservation_id", reservationId), checkoutHeaders(token, key)),
                OrderResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private ResponseEntity<OrderResponse> getOrder(String token, String orderId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return rest.exchange("/api/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(headers), OrderResponse.class);
    }

    private void postWebhook(String paymentId, String orderId, String status, boolean validSignature) throws Exception {
        byte[] body = objectMapper.writeValueAsBytes(Map.of(
                "payment_id", paymentId,
                "order_id", orderId,
                "status", status
        ));
        long timestamp = Clock.systemUTC().instant().getEpochSecond();
        String signature = validSignature
                ? WebhookSignatures.header(WEBHOOK_SECRET, timestamp, body)
                : "t=" + timestamp + ",v1=deadbeef";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Signature", signature);
        ResponseEntity<Map> response = rest.exchange(
                "/api/payments/webhook",
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                Map.class
        );
        if (validSignature) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        } else {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private String paymentId(String orderId) {
        return jdbc.queryForObject(
                "SELECT payment_id FROM checkout.orders WHERE id = ?::uuid",
                String.class,
                orderId
        );
    }

    private static String token() {
        return new AccessTokenService(TOKEN_SECRET, 3600, Clock.systemUTC()).issue(USER_ID);
    }

    private static HttpHeaders checkoutHeaders(String token, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static final class StubReservation {
        private final String reservationId;
        private final String userId;
        private volatile String status = "ACTIVE";

        private StubReservation(String reservationId, String userId) {
            this.reservationId = reservationId;
            this.userId = userId;
        }

        private String json() {
            return """
                    {"reservation_id":"%s","store_id":"store-1","product_id":"sku-hot-1","user_id":"%s","qty":1,"status":"%s","order_id":null,"expires_at":"2026-12-25T15:00:00Z"}
                    """.formatted(reservationId, userId, status);
        }
    }
}
