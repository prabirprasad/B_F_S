package com.blinkut.checkout.service;

import com.blinkut.checkout.client.InventoryClient;
import com.blinkut.checkout.client.PaymentClient;
import com.blinkut.checkout.config.CheckoutProperties;
import com.blinkut.checkout.domain.OrderRecord;
import com.blinkut.checkout.jdbc.CheckoutRepository;
import com.blinkut.checkout.metrics.CheckoutMetrics;
import io.micrometer.core.instrument.Timer;
import com.blinkut.contracts.api.OrderResponse;
import com.blinkut.contracts.api.PaymentResponse;
import com.blinkut.contracts.api.ReservationView;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.contracts.event.ReleaseReasons;
import com.blinkut.platform.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final CheckoutRepository repository;
    private final OutboxWriter outboxWriter;
    private final InventoryClient inventoryClient;
    private final PaymentClient paymentClient;
    private final CheckoutProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final CheckoutMetrics metrics;

    public CheckoutService(
            CheckoutRepository repository,
            OutboxWriter outboxWriter,
            InventoryClient inventoryClient,
            PaymentClient paymentClient,
            CheckoutProperties properties,
            PlatformTransactionManager transactionManager,
            CheckoutMetrics metrics
    ) {
        this.repository = repository;
        this.outboxWriter = outboxWriter;
        this.inventoryClient = inventoryClient;
        this.paymentClient = paymentClient;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
    }

    public OrderResponse checkout(String userId, String reservationIdRaw, String idempotencyKey) {
        Timer.Sample sample = metrics.startCheckout();
        try {
            return doCheckout(userId, reservationIdRaw, idempotencyKey);
        } finally {
            metrics.recordCheckout(sample);
        }
    }

    private OrderResponse doCheckout(String userId, String reservationIdRaw, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw ApiException.validation("Idempotency-Key is required");
        }
        UUID reservationId = parseId(reservationIdRaw, "reservation_id");

        OrderRecord existing = repository.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            requireOwner(existing, userId);
            requireSameReservation(existing, reservationId);
            return resume(existing);
        }

        ReservationView reservation = inventoryClient.get(reservationId.toString());
        if (!userId.equals(reservation.userId())) {
            throw ApiException.reservationUnavailable("Reservation belongs to another user");
        }
        if (!"ACTIVE".equals(reservation.status()) && !"HELD".equals(reservation.status())) {
            throw ApiException.reservationUnavailable("Reservation is not available for checkout");
        }

        OrderRecord created;
        try {
            created = insertPending(userId, reservationId, reservation, idempotencyKey);
        } catch (DuplicateKeyException ex) {
            OrderRecord raced = repository.findByIdempotencyKey(idempotencyKey).orElse(null);
            if (raced != null) {
                requireOwner(raced, userId);
                requireSameReservation(raced, reservationId);
                return resume(raced);
            }
            throw ApiException.conflict("Reservation already has an order");
        }
        return resume(created);
    }

    public OrderResponse getOrder(String userId, String orderIdRaw) {
        UUID orderId = parseId(orderIdRaw, "order id");
        OrderRecord order = repository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));
        requireOwner(order, userId);
        return toResponse(order);
    }

    public void confirmPaid(OrderRecord order) {
        if (order.paymentId() != null) {
            transactionTemplate.executeWithoutResult(status -> repository.attachPayment(order.id(), order.paymentId()));
        }
        ApiException lastFailure = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                inventoryClient.confirm(order.reservationId().toString());
                lastFailure = null;
                break;
            } catch (ApiException ex) {
                lastFailure = ex;
                ReservationView current = inventoryClient.get(order.reservationId().toString());
                if ("CONFIRMED".equals(current.status())) {
                    lastFailure = null;
                    break;
                }
                if ("RELEASED".equals(current.status())) {
                    metrics.confirmFailedAfterPay();
                    log.error("Paid order {} lost its reservation; refunding", order.id());
                    refundAndFail(order, ReleaseReasons.CHECKOUT_FAILED);
                    return;
                }
                if (attempt < 3) {
                    sleepQuietly(50L * attempt);
                }
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        OrderRecord latest = repository.findById(order.id()).orElse(order);
        if (OrderRecord.FAILED.equals(latest.status())) {
            metrics.confirmFailedAfterPay();
            log.error("Order {} failed after inventory confirm; refunding payment", latest.id());
            if (latest.paymentId() != null) {
                paymentClient.refund(latest.paymentId());
            }
            refundLateSuccess(latest);
            return;
        }
        markConfirmed(latest);
    }

    public void failPending(OrderRecord order, String reason) {
        OrderRecord latest = repository.findById(order.id()).orElse(order);
        if (!OrderRecord.PENDING.equals(latest.status())) {
            return;
        }
        try {
            inventoryClient.release(latest.reservationId().toString(), reason);
        } catch (ApiException ex) {
            ReservationView current = inventoryClient.get(latest.reservationId().toString());
            if ("CONFIRMED".equals(current.status())) {
                markConfirmed(latest);
                return;
            }
            if (!"RELEASED".equals(current.status())) {
                throw ex;
            }
        }
        ReservationView current = inventoryClient.get(latest.reservationId().toString());
        if ("CONFIRMED".equals(current.status())) {
            markConfirmed(latest);
            return;
        }
        markFailed(latest, reason);
    }

    public void refundLateSuccess(OrderRecord order) {
        if (order.paymentId() != null) {
            transactionTemplate.executeWithoutResult(status -> repository.attachPayment(order.id(), order.paymentId()));
            paymentClient.refund(order.paymentId());
        }
        transactionTemplate.executeWithoutResult(status -> {
            OrderRecord locked = repository.lockById(order.id())
                    .orElseThrow(() -> ApiException.notFound("Order not found"));
            if (!OrderRecord.FAILED.equals(locked.status())) {
                return;
            }
            if (repository.webhookProcessed(locked.paymentId(), "REFUNDED")) {
                return;
            }
            outboxWriter.write(
                    EventTypes.ORDER_PAYMENT_REFUNDED,
                    "order",
                    locked.id().toString(),
                    locked.version(),
                    locked.id().toString(),
                    refundedPayload(locked)
            );
            if (locked.paymentId() != null) {
                repository.markWebhookProcessed(locked.paymentId(), "REFUNDED");
            }
        });
    }

    OrderResponse resume(OrderRecord order) {
        if (!OrderRecord.PENDING.equals(order.status())) {
            return toResponse(order);
        }
        try {
            inventoryClient.hold(order.reservationId().toString(), order.userId(), order.id().toString());
        } catch (ApiException ex) {
            if (ex.status().is5xxServerError()) {
                throw ex;
            }
            failPending(order, ReleaseReasons.CHECKOUT_FAILED);
            throw ex;
        }
        if (order.paymentId() == null) {
            PaymentResponse payment;
            try {
                payment = paymentClient.create(order.id().toString(), order.amount());
            } catch (ApiException ex) {
                if (ex.status().is5xxServerError()) {
                    throw ex;
                }
                failPending(order, ReleaseReasons.CHECKOUT_FAILED);
                throw ex;
            } catch (RuntimeException ex) {
                throw ApiException.unavailable("Payment create failed");
            }
            if (payment == null || payment.id() == null) {
                throw ApiException.unavailable("Payment create failed");
            }
            UUID orderId = order.id();
            String paymentId = payment.id();
            transactionTemplate.executeWithoutResult(status -> repository.attachPayment(orderId, paymentId));
            order = repository.findById(orderId).orElse(order);
        }
        return toResponse(order);
    }

    private OrderRecord insertPending(
            String userId,
            UUID reservationId,
            ReservationView reservation,
            String idempotencyKey
    ) {
        UUID orderId = UUID.randomUUID();
        int amount = Math.multiplyExact(properties.unitPrice(), reservation.qty());
        OrderRecord order = new OrderRecord(
                orderId,
                userId,
                reservationId,
                reservation.storeId(),
                reservation.productId(),
                reservation.qty(),
                amount,
                OrderRecord.PENDING,
                null,
                null,
                1,
                null
        );
        transactionTemplate.executeWithoutResult(status -> {
            repository.insertOrder(order, properties.paymentTimeoutSeconds());
            repository.insertIdempotency(idempotencyKey, userId, reservationId, orderId);
            outboxWriter.write(
                    EventTypes.ORDER_PLACED,
                    "order",
                    orderId.toString(),
                    1,
                    orderId.toString(),
                    placedPayload(order)
            );
        });
        return repository.findById(orderId).orElse(order);
    }

    private void markConfirmed(OrderRecord order) {
        transactionTemplate.executeWithoutResult(status -> {
            OrderRecord locked = repository.lockById(order.id())
                    .orElseThrow(() -> ApiException.notFound("Order not found"));
            if (OrderRecord.CONFIRMED.equals(locked.status())) {
                return;
            }
            if (!OrderRecord.PENDING.equals(locked.status())) {
                return;
            }
            long version = repository.markConfirmed(locked.id())
                    .orElseThrow(() -> ApiException.conflict("Order could not be confirmed"));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("orderId", locked.id().toString());
            payload.put("userId", locked.userId());
            payload.put("reservationId", locked.reservationId().toString());
            payload.put("paymentId", locked.paymentId());
            payload.put("status", OrderRecord.CONFIRMED);
            outboxWriter.write(
                    EventTypes.ORDER_CONFIRMED,
                    "order",
                    locked.id().toString(),
                    version,
                    locked.id().toString(),
                    payload
            );
        });
    }

    private void markFailed(OrderRecord order, String reason) {
        transactionTemplate.executeWithoutResult(status -> {
            OrderRecord locked = repository.lockById(order.id())
                    .orElseThrow(() -> ApiException.notFound("Order not found"));
            if (!OrderRecord.PENDING.equals(locked.status())) {
                return;
            }
            long version = repository.markFailed(locked.id(), reason)
                    .orElseThrow(() -> ApiException.conflict("Order could not be failed"));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("orderId", locked.id().toString());
            payload.put("userId", locked.userId());
            payload.put("reservationId", locked.reservationId().toString());
            payload.put("reason", reason);
            payload.put("status", OrderRecord.FAILED);
            outboxWriter.write(
                    EventTypes.ORDER_FAILED,
                    "order",
                    locked.id().toString(),
                    version,
                    locked.id().toString(),
                    payload
            );
        });
    }

    private void refundAndFail(OrderRecord order, String reason) {
        if (order.paymentId() != null) {
            paymentClient.refund(order.paymentId());
        }
        markFailed(order, reason);
        refundLateSuccess(repository.findById(order.id()).orElse(order));
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void requireOwner(OrderRecord order, String userId) {
        if (!order.userId().equals(userId)) {
            throw ApiException.notFound("Order not found");
        }
    }

    private static void requireSameReservation(OrderRecord order, UUID reservationId) {
        if (!order.reservationId().equals(reservationId)) {
            throw ApiException.conflict("Idempotency-Key is already bound to another reservation");
        }
    }

    static OrderResponse toResponse(OrderRecord order) {
        return new OrderResponse(order.id().toString(), order.status(), order.reservationId().toString());
    }

    static UUID parseId(String raw, String field) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation(field + " must be a UUID");
        }
    }

    private static Map<String, Object> placedPayload(OrderRecord order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", order.id().toString());
        payload.put("userId", order.userId());
        payload.put("reservationId", order.reservationId().toString());
        payload.put("storeId", order.storeId());
        payload.put("productId", order.productId());
        payload.put("qty", order.qty());
        payload.put("amount", order.amount());
        payload.put("status", OrderRecord.PENDING);
        return payload;
    }

    private static Map<String, Object> refundedPayload(OrderRecord order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", order.id().toString());
        payload.put("userId", order.userId());
        payload.put("paymentId", order.paymentId());
        payload.put("reason", "LATE_SUCCESS_AFTER_FAILURE");
        return payload;
    }
}
