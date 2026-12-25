package com.blinkut.checkout.service;

import com.blinkut.checkout.domain.OrderRecord;
import com.blinkut.checkout.jdbc.CheckoutRepository;
import com.blinkut.contracts.event.ReleaseReasons;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

@Component
public class PaymentTimeoutSweeper {

    private static final Logger log = LoggerFactory.getLogger(PaymentTimeoutSweeper.class);

    private final CheckoutRepository repository;
    private final CheckoutService checkoutService;
    private final TransactionTemplate transactionTemplate;

    public PaymentTimeoutSweeper(
            CheckoutRepository repository,
            CheckoutService checkoutService,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.checkoutService = checkoutService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${blinkut.checkout.timeout-sweep-ms:1000}")
    public void sweep() {
        List<UUID> timedOut = transactionTemplate.execute(status -> repository.lockTimedOutOrderIds(50));
        if (timedOut == null || timedOut.isEmpty()) {
            return;
        }
        for (UUID orderId : timedOut) {
            try {
                OrderRecord order = repository.findById(orderId).orElse(null);
                if (order == null || !OrderRecord.PENDING.equals(order.status())) {
                    continue;
                }
                putCorrelation(orderId);
                checkoutService.failPending(order, ReleaseReasons.PAYMENT_TIMEOUT);
            } catch (RuntimeException ex) {
                log.warn("Payment timeout handling failed for order {}", orderId, ex);
            } finally {
                MDC.remove(CorrelationIds.MDC_KEY);
            }
        }
    }

    private void putCorrelation(UUID orderId) {
        String correlationId = repository.findCorrelationId(orderId);
        if (correlationId != null && !correlationId.isBlank()) {
            MDC.put(CorrelationIds.MDC_KEY, correlationId);
        }
    }
}
