package com.blinkut.checkout.service;

import com.blinkut.checkout.config.CheckoutProperties;
import com.blinkut.checkout.domain.OrderRecord;
import com.blinkut.checkout.jdbc.CheckoutRepository;
import com.blinkut.checkout.metrics.CheckoutMetrics;
import com.blinkut.contracts.api.PaymentWebhookRequest;
import com.blinkut.contracts.event.ReleaseReasons;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.auth.WebhookSignatures;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.Clock;
import java.util.UUID;

@Service
public class PaymentWebhookService {

    private final CheckoutRepository repository;
    private final CheckoutService checkoutService;
    private final CheckoutProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final CheckoutMetrics metrics;

    public PaymentWebhookService(
            CheckoutRepository repository,
            CheckoutService checkoutService,
            CheckoutProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            PlatformTransactionManager transactionManager,
            CheckoutMetrics metrics
    ) {
        this.repository = repository;
        this.checkoutService = checkoutService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
    }

    public void handle(String signatureHeader, byte[] rawBody) {
        if (!WebhookSignatures.verify(
                properties.webhookSecret(),
                signatureHeader,
                rawBody,
                properties.webhookSkewSeconds(),
                clock
        )) {
            metrics.webhookFailed();
            throw ApiException.unauthorized("Invalid webhook signature");
        }
        PaymentWebhookRequest request = parse(rawBody);
        if (request.paymentId() == null || request.orderId() == null || request.status() == null) {
            throw ApiException.validation("Webhook body is incomplete");
        }
        UUID orderId = CheckoutService.parseId(request.orderId(), "order_id");
        OrderRecord order = repository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));
        if (order.paymentId() != null && !order.paymentId().equals(request.paymentId())) {
            throw ApiException.conflict("Payment does not match order");
        }

        if ("SUCCEEDED".equals(request.status())) {
            if (repository.webhookProcessed(request.paymentId(), "SUCCEEDED")
                    && !OrderRecord.PENDING.equals(order.status())) {
                metrics.webhookAccepted();
                return;
            }
            onSuccess(order, request.paymentId());
            metrics.webhookAccepted();
            return;
        }
        if ("FAILED".equals(request.status())) {
            if (repository.webhookProcessed(request.paymentId(), "FAILED")
                    && !OrderRecord.PENDING.equals(order.status())) {
                metrics.webhookAccepted();
                return;
            }
            onFailure(order, request.paymentId());
            metrics.webhookAccepted();
            return;
        }
        metrics.webhookFailed();
        throw ApiException.validation("Unknown payment status");
    }

    private void onSuccess(OrderRecord order, String paymentId) {
        OrderRecord locked = lock(order.id());
        if (OrderRecord.CONFIRMED.equals(locked.status())) {
            markProcessed(paymentId, "SUCCEEDED");
            return;
        }
        if (OrderRecord.FAILED.equals(locked.status())) {
            checkoutService.refundLateSuccess(withPayment(locked, paymentId));
            markProcessed(paymentId, "SUCCEEDED");
            return;
        }
        checkoutService.confirmPaid(withPayment(locked, paymentId));
        markProcessed(paymentId, "SUCCEEDED");
    }

    private void onFailure(OrderRecord order, String paymentId) {
        OrderRecord locked = lock(order.id());
        if (OrderRecord.PENDING.equals(locked.status())) {
            checkoutService.failPending(locked, ReleaseReasons.PAYMENT_FAILED);
        }
        markProcessed(paymentId, "FAILED");
    }

    private OrderRecord lock(UUID orderId) {
        return transactionTemplate.execute(status -> repository.lockById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found")));
    }

    private void markProcessed(String paymentId, String status) {
        transactionTemplate.executeWithoutResult(tx -> repository.markWebhookProcessed(paymentId, status));
    }

    private PaymentWebhookRequest parse(byte[] rawBody) {
        try {
            return objectMapper.readValue(rawBody, PaymentWebhookRequest.class);
        } catch (IOException ex) {
            throw ApiException.validation("Webhook body is not valid JSON");
        }
    }

    private static OrderRecord withPayment(OrderRecord order, String paymentId) {
        if (order.paymentId() != null) {
            return order;
        }
        return new OrderRecord(
                order.id(),
                order.userId(),
                order.reservationId(),
                order.storeId(),
                order.productId(),
                order.qty(),
                order.amount(),
                order.status(),
                paymentId,
                order.failureReason(),
                order.version(),
                order.paymentDeadline()
        );
    }
}
