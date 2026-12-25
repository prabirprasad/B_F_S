package com.blinkut.inventory;

import com.blinkut.contracts.api.EvalSetupResponse;
import com.blinkut.contracts.api.ReserveResponse;
import com.blinkut.inventory.jdbc.InventoryRepository;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class InventoryApiIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9-alpine")
            .withDatabaseName("blinkut")
            .withUsername("blinkut")
            .withPassword("blinkut");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("blinkut.inventory.eval-enabled", () -> "true");
        registry.add("blinkut.inventory.internal-token", () -> "test-internal-token");
        registry.add("blinkut.inventory.token-secret", () -> "test-secret-value-32-bytes-min");
        registry.add("blinkut.inventory.sweeper-interval-ms", () -> "60000");
        registry.add("blinkut.inventory.outbox-relay-enabled", () -> "false");
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    InventoryRepository repository;

    @Test
    void evalSetupAndReserveUntilSoldOut() {
        EvalSetupResponse setup = seed("store-a", "sku-a", 2, 3);
        assertThat(setup.users()).hasSize(3);

        ReserveResponse first = reserve(setup.users().get(0).token(), "store-a", "sku-a", 1);
        ReserveResponse second = reserve(setup.users().get(1).token(), "store-a", "sku-a", 1);
        assertThat(first.reservationId()).isNotBlank();
        assertThat(second.reservationId()).isNotBlank();

        ResponseEntity<Map> soldOut = reserveRaw(setup.users().get(2).token(), "store-a", "sku-a", 1);
        assertThat(soldOut.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(soldOut.getBody()).containsEntry("code", "SOLD_OUT");

        var stock = repository.findStock("store-a", "sku-a").orElseThrow();
        assertThat(stock.available()).isZero();
        assertThat(stock.reserved()).isEqualTo(2);
        assertThat(stock.onHand()).isEqualTo(2);
        assertThat(repository.unpublishedOutboxCount()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void concurrentReserveNeverOversells() throws Exception {
        int stock = 40;
        int buyers = 120;
        EvalSetupResponse setup = seed("store-hot", "sku-hot", stock, buyers);

        ExecutorService pool = Executors.newFixedThreadPool(32);
        AtomicInteger created = new AtomicInteger();
        AtomicInteger soldOut = new AtomicInteger();
        List<Callable<Void>> tasks = new ArrayList<>();
        for (EvalSetupResponse.EvalUser user : setup.users()) {
            tasks.add(() -> {
                ResponseEntity<Map> response = reserveRaw(user.token(), "store-hot", "sku-hot", 1);
                if (response.getStatusCode() == HttpStatus.CREATED) {
                    created.incrementAndGet();
                } else if (response.getStatusCode() == HttpStatus.CONFLICT) {
                    soldOut.incrementAndGet();
                } else {
                    throw new IllegalStateException("Unexpected status " + response.getStatusCode());
                }
                return null;
            });
        }

        for (Future<Void> future : pool.invokeAll(tasks)) {
            future.get();
        }
        pool.shutdown();

        var remaining = repository.findStock("store-hot", "sku-hot").orElseThrow();
        assertThat(created.get()).isEqualTo(stock);
        assertThat(soldOut.get()).isEqualTo(buyers - stock);
        assertThat(remaining.available()).isZero();
        assertThat(remaining.reserved()).isEqualTo(stock);
        assertThat(remaining.onHand()).isEqualTo(stock);
        assertThat(remaining.available()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void holdConfirmAndReleaseAreIdempotentAndSafe() {
        EvalSetupResponse setup = seed("store-b", "sku-b", 1, 1);
        ReserveResponse reserved = reserve(setup.users().get(0).token(), "store-b", "sku-b", 1);
        String reservationId = reserved.reservationId();
        String orderId = UUID.randomUUID().toString();

        HttpHeaders internal = internalHeaders();
        ResponseEntity<Map> viewed = rest.exchange(
                "/internal/reservations/" + reservationId,
                HttpMethod.GET,
                new HttpEntity<>(internal),
                Map.class
        );
        assertThat(viewed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(viewed.getBody()).containsEntry("status", "ACTIVE");

        Map<String, String> holdBody = Map.of(
                "user_id", setup.users().get(0).id(),
                "order_id", orderId
        );
        ResponseEntity<Map> held = rest.exchange(
                "/internal/reservations/" + reservationId + "/hold",
                HttpMethod.POST,
                new HttpEntity<>(holdBody, internal),
                Map.class
        );
        ResponseEntity<Map> heldAgain = rest.exchange(
                "/internal/reservations/" + reservationId + "/hold",
                HttpMethod.POST,
                new HttpEntity<>(holdBody, internal),
                Map.class
        );
        assertThat(held.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(heldAgain.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> confirmed = rest.exchange(
                "/internal/reservations/" + reservationId + "/confirm",
                HttpMethod.POST,
                new HttpEntity<>(internal),
                Map.class
        );
        ResponseEntity<Map> confirmedAgain = rest.exchange(
                "/internal/reservations/" + reservationId + "/confirm",
                HttpMethod.POST,
                new HttpEntity<>(internal),
                Map.class
        );
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmedAgain.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> releaseAfterConfirm = rest.exchange(
                "/internal/reservations/" + reservationId + "/release",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reason", "USER_CANCELLED"), internal),
                Map.class
        );
        assertThat(releaseAfterConfirm.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(releaseAfterConfirm.getBody()).containsEntry("status", "CONFIRMED");

        var stock = repository.findStock("store-b", "sku-b").orElseThrow();
        assertThat(stock.onHand()).isZero();
        assertThat(stock.reserved()).isZero();
        assertThat(stock.available()).isZero();
    }

    @Test
    void evalResetClearsOpenReservationsAndRestoresExactStock() {
        EvalSetupResponse first = seed("store-c", "sku-c", 5, 2);
        reserve(first.users().get(0).token(), "store-c", "sku-c", 1);
        EvalSetupResponse second = seed("store-c", "sku-c", 5, 1);

        var stock = repository.findStock("store-c", "sku-c").orElseThrow();
        assertThat(stock.available()).isEqualTo(5);
        assertThat(stock.reserved()).isZero();
        assertThat(stock.onHand()).isEqualTo(5);

        ReserveResponse reserved = reserve(second.users().get(0).token(), "store-c", "sku-c", 1);
        assertThat(reserved.reservationId()).isNotBlank();
    }

    @Test
    void reserveRequiresBearerToken() {
        seed("store-d", "sku-d", 1, 1);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> response = rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("store_id", "store-d", "product_id", "sku-d", "qty", 1), headers),
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private EvalSetupResponse seed(String storeId, String productId, int stock, int users) {
        ResponseEntity<EvalSetupResponse> response = rest.postForEntity(
                "/api/eval/setup",
                Map.of(
                        "store_id", storeId,
                        "product_id", productId,
                        "stock", stock,
                        "users", users
                ),
                EvalSetupResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private ReserveResponse reserve(String token, String storeId, String productId, int qty) {
        ResponseEntity<ReserveResponse> response = rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(
                        Map.of("store_id", storeId, "product_id", productId, "qty", qty),
                        bearer(token)
                ),
                ReserveResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private ResponseEntity<Map> reserveRaw(String token, String storeId, String productId, int qty) {
        return rest.exchange(
                "/api/cart/reserve",
                HttpMethod.POST,
                new HttpEntity<>(
                        Map.of("store_id", storeId, "product_id", productId, "qty", qty),
                        bearer(token)
                ),
                Map.class
        );
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }

    private static HttpHeaders internalHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Token", "test-internal-token");
        return headers;
    }
}
