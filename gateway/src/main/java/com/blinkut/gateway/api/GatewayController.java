package com.blinkut.gateway.api;

import com.blinkut.contracts.api.CheckoutRequest;
import com.blinkut.contracts.api.ErrorCode;
import com.blinkut.contracts.api.ErrorResponse;
import com.blinkut.contracts.api.EvalSetupRequest;
import com.blinkut.contracts.api.EvalSetupResponse;
import com.blinkut.contracts.api.NearestStoresResponse;
import com.blinkut.contracts.api.OrderResponse;
import com.blinkut.contracts.api.PaymentWebhookRequest;
import com.blinkut.contracts.api.ReserveNearestRequest;
import com.blinkut.contracts.api.ReserveNearestResponse;
import com.blinkut.contracts.api.ReserveRequest;
import com.blinkut.contracts.api.ReserveResponse;
import com.blinkut.contracts.api.StoreProductsResponse;
import com.blinkut.gateway.config.GatewayProperties;
import com.blinkut.gateway.limit.Bulkheads;
import com.blinkut.gateway.limit.OutboxBackpressure;
import com.blinkut.gateway.limit.RateLimiter;
import com.blinkut.gateway.limit.SoldOutHints;
import com.blinkut.gateway.limit.WaitingRoom;
import com.blinkut.gateway.metrics.GatewayMetrics;
import com.blinkut.gateway.proxy.BackendProxy;
import com.blinkut.gateway.security.GatewayAuthFilter;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;

@RestController
@Tag(name = "Gateway")
public class GatewayController {

    private final GatewayProperties properties;
    private final BackendProxy proxy;
    private final RateLimiter rateLimiter;
    private final WaitingRoom waitingRoom;
    private final Bulkheads bulkheads;
    private final SoldOutHints soldOutHints;
    private final OutboxBackpressure backpressure;
    private final ObjectMapper objectMapper;
    private final GatewayMetrics metrics;

    public GatewayController(
            GatewayProperties properties,
            BackendProxy proxy,
            RateLimiter rateLimiter,
            WaitingRoom waitingRoom,
            Bulkheads bulkheads,
            SoldOutHints soldOutHints,
            OutboxBackpressure backpressure,
            ObjectMapper objectMapper,
            GatewayMetrics metrics
    ) {
        this.properties = properties;
        this.proxy = proxy;
        this.rateLimiter = rateLimiter;
        this.waitingRoom = waitingRoom;
        this.bulkheads = bulkheads;
        this.soldOutHints = soldOutHints;
        this.backpressure = backpressure;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @GetMapping("/api/stores/{storeId}/products")
    @Operation(summary = "List products for a store (public read-only catalogue)")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = StoreProductsResponse.class)))
    public ResponseEntity<byte[]> products(@PathVariable String storeId, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardClient(request, true);
        if (limited != null) {
            return limited;
        }
        if (!bulkheads.tryCatalog()) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            return proxy.forward(properties.catalogBaseUrl(), properties.catalogReadTimeoutMs(), request, null);
        } catch (ResourceAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(errorBytes(ErrorCode.INTERNAL_ERROR, "Catalog unavailable"));
        } finally {
            bulkheads.releaseCatalog();
        }
    }

    @GetMapping("/api/products/{productId}/nearest")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Rank stores for a product by distance")
    @Parameter(name = "lat", in = ParameterIn.QUERY, required = true)
    @Parameter(name = "lng", in = ParameterIn.QUERY, required = true)
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = NearestStoresResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token")
    public ResponseEntity<byte[]> nearest(@PathVariable String productId, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardClient(request, false);
        if (limited != null) {
            return limited;
        }
        if (!bulkheads.tryInventory()) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            return proxy.forward(properties.inventoryBaseUrl(), properties.inventoryReadTimeoutMs(), request, null);
        } catch (ResourceAccessException ex) {
            return tooManyRequests(properties.retryAfterSeconds());
        } finally {
            bulkheads.releaseInventory();
        }
    }

    @PostMapping("/api/cart/reserve-nearest")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Reserve from the nearest store that has stock")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = ReserveNearestRequest.class)))
    @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = ReserveNearestResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token")
    @ApiResponse(responseCode = "409", description = "Sold out")
    @ApiResponse(responseCode = "429", description = "Rate limit or inventory shed")
    public ResponseEntity<byte[]> reserveNearest(@RequestBody byte[] body, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardWrite(request);
        if (limited != null) {
            metrics.reserveShed();
            return limited;
        }
        if (!bulkheads.tryInventory()) {
            metrics.reserveShed();
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            ResponseEntity<byte[]> response = proxy.forward(
                    properties.inventoryBaseUrl(),
                    properties.inventoryReadTimeoutMs(),
                    request,
                    body
            );
            if (response.getStatusCode().value() == 409) {
                metrics.reserveSoldOut();
            } else if (response.getStatusCode().value() == 429) {
                metrics.reserveShed();
            }
            return response;
        } catch (ResourceAccessException ex) {
            metrics.reserveShed();
            return tooManyRequests(properties.retryAfterSeconds());
        } finally {
            bulkheads.releaseInventory();
        }
    }

    @PostMapping("/api/cart/reserve")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Reserve stock")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = ReserveRequest.class)))
    @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = ReserveResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token")
    @ApiResponse(responseCode = "409", description = "Sold out")
    @ApiResponse(responseCode = "429", description = "Waiting room or rate limit, Retry-After is set")
    public ResponseEntity<byte[]> reserve(@RequestBody byte[] body, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardWrite(request);
        if (limited != null) {
            metrics.reserveShed();
            return limited;
        }
        ReserveRequest reserveRequest = parseReserve(body);
        String userId = (String) request.getAttribute(GatewayAuthFilter.USER_ID_ATTRIBUTE);
        if (soldOutHints.soldOut(reserveRequest.storeId(), reserveRequest.productId())) {
            metrics.reserveSoldOut();
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(errorBytes(ErrorCode.SOLD_OUT, "Product is sold out"));
        }
        WaitingRoom.Admission admission = waitingRoom.admit(
                reserveRequest.storeId(),
                reserveRequest.productId(),
                userId
        );
        if (!admission.admitted()) {
            metrics.reserveShed();
            return waitingRoom(admission);
        }
        if (!bulkheads.tryInventory()) {
            metrics.reserveShed();
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            ResponseEntity<byte[]> response = proxy.forward(
                    properties.inventoryBaseUrl(),
                    properties.inventoryReadTimeoutMs(),
                    request,
                    body
            );
            if (response.getStatusCode().value() == 409) {
                metrics.reserveSoldOut();
            } else if (response.getStatusCode().value() == 429) {
                metrics.reserveShed();
            }
            return response;
        } catch (ResourceAccessException ex) {
            metrics.reserveShed();
            return tooManyRequests(properties.retryAfterSeconds());
        } finally {
            bulkheads.releaseInventory();
        }
    }

    @PostMapping("/api/checkout")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Start checkout")
    @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true, description = "Retrying with the same key returns the same order")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = CheckoutRequest.class)))
    @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token")
    @ApiResponse(responseCode = "409", description = "Reservation already checked out")
    @ApiResponse(responseCode = "429", description = "Rate limit or checkout shed, Retry-After is set")
    public ResponseEntity<byte[]> checkout(@RequestBody byte[] body, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardWrite(request);
        if (limited != null) {
            metrics.checkoutShed();
            return limited;
        }
        if (!bulkheads.tryCheckout()) {
            metrics.checkoutShed();
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            ResponseEntity<byte[]> response = proxy.forward(
                    properties.checkoutBaseUrl(),
                    properties.checkoutReadTimeoutMs(),
                    request,
                    body
            );
            if (response.getStatusCode().value() == 429) {
                metrics.checkoutShed();
            }
            return response;
        } catch (ResourceAccessException ex) {
            metrics.checkoutShed();
            return tooManyRequests(properties.retryAfterSeconds());
        } finally {
            bulkheads.releaseCheckout();
        }
    }

    @GetMapping("/api/orders/{id}")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Read order status")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = OrderResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token")
    public ResponseEntity<byte[]> order(@PathVariable String id, HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardClient(request, false);
        if (limited != null) {
            return limited;
        }
        if (!bulkheads.tryCheckout()) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            return proxy.forward(properties.checkoutBaseUrl(), properties.checkoutReadTimeoutMs(), request, null);
        } catch (ResourceAccessException ex) {
            return tooManyRequests(properties.retryAfterSeconds());
        } finally {
            bulkheads.releaseCheckout();
        }
    }

    @PostMapping("/api/payments/webhook")
    @Operation(summary = "Forward a signed payment webhook")
    @Parameter(name = "X-Signature", in = ParameterIn.HEADER, required = true, description = "t=<unix seconds>,v1=<hex HMAC-SHA256 of t + '.' + raw body>")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = PaymentWebhookRequest.class)))
    public ResponseEntity<byte[]> webhook(@RequestBody byte[] body, HttpServletRequest request) {
        try {
            return proxy.forward(properties.checkoutBaseUrl(), properties.checkoutReadTimeoutMs(), request, body);
        } catch (ResourceAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(errorBytes(ErrorCode.INTERNAL_ERROR, "Checkout unavailable"));
        }
    }

    @PostMapping("/api/eval/setup")
    @Operation(summary = "Seed stock and issue shopper tokens")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(schema = @Schema(implementation = EvalSetupRequest.class)))
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = EvalSetupResponse.class)))
    @ApiResponse(responseCode = "404", description = "EVAL_ENABLED is false")
    public ResponseEntity<byte[]> evalSetup(@RequestBody byte[] body, HttpServletRequest request) {
        if (!properties.evalEnabled()) {
            throw ApiException.notFound("Not found");
        }
        String configuredAdminToken = properties.evalAdminToken();
        String suppliedAdminToken = request.getHeader("X-Eval-Admin-Token");
        if (configuredAdminToken == null || configuredAdminToken.isBlank()
                || suppliedAdminToken == null
                || !MessageDigest.isEqual(
                        configuredAdminToken.getBytes(StandardCharsets.UTF_8),
                        suppliedAdminToken.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(errorBytes(ErrorCode.UNAUTHORIZED, "Evaluation admin token required"));
        }
        if (!rateLimiter.allowIp(clientIp(request))) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        try {
            return proxy.forward(properties.inventoryBaseUrl(), properties.inventoryReadTimeoutMs(), request, body);
        } catch (ResourceAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(errorBytes(ErrorCode.INTERNAL_ERROR, "Inventory unavailable"));
        }
    }

    private ResponseEntity<byte[]> guardWrite(HttpServletRequest request) {
        ResponseEntity<byte[]> limited = guardClient(request, false);
        if (limited != null) {
            return limited;
        }
        if (backpressure.shedding()) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        return null;
    }

    private ResponseEntity<byte[]> guardClient(HttpServletRequest request, boolean catalog) {
        String userId = (String) request.getAttribute(GatewayAuthFilter.USER_ID_ATTRIBUTE);
        // Public catalogue requests have no user principal; protect them with the IP limiter only.
        if (!rateLimiter.allowIp(clientIp(request), catalog)) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        if (userId != null && !rateLimiter.allowUser(userId, catalog)) {
            return tooManyRequests(properties.retryAfterSeconds());
        }
        return null;
    }

    private ReserveRequest parseReserve(byte[] body) {
        try {
            ReserveRequest request = objectMapper.readValue(body, ReserveRequest.class);
            if (request.storeId() == null || request.storeId().isBlank()
                    || request.productId() == null || request.productId().isBlank()) {
                throw ApiException.validation("store_id and product_id are required");
            }
            return request;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.validation("Request validation failed");
        }
    }

    private ResponseEntity<byte[]> tooManyRequests(int retryAfterSeconds) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Integer.toString(Math.max(retryAfterSeconds, 1)));
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new ResponseEntity<>(
                errorBytes(ErrorCode.RATE_LIMITED, "Load shed"),
                headers,
                HttpStatus.TOO_MANY_REQUESTS
        );
    }

    private ResponseEntity<byte[]> waitingRoom(WaitingRoom.Admission admission) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Integer.toString(Math.max(admission.retryAfterSeconds(), 1)));
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            byte[] body = objectMapper.writeValueAsBytes(new ErrorResponse(
                    ErrorCode.RATE_LIMITED,
                    "Waiting room",
                    MDC.get(CorrelationIds.MDC_KEY),
                    (int) admission.position()
            ));
            return new ResponseEntity<>(body, headers, HttpStatus.TOO_MANY_REQUESTS);
        } catch (Exception ex) {
            return tooManyRequests(admission.retryAfterSeconds());
        }
    }

    private byte[] errorBytes(ErrorCode code, String message) {
        try {
            return objectMapper.writeValueAsBytes(new ErrorResponse(code, message, MDC.get(CorrelationIds.MDC_KEY)));
        } catch (Exception ex) {
            return ("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}").getBytes();
        }
    }

    static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }
}
