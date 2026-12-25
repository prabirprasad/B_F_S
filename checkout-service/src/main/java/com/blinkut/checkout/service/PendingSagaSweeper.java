package com.blinkut.checkout.service;

import com.blinkut.checkout.domain.OrderRecord;
import com.blinkut.checkout.jdbc.CheckoutRepository;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class PendingSagaSweeper {

    private static final Logger log = LoggerFactory.getLogger(PendingSagaSweeper.class);

    private final CheckoutRepository repository;
    private final CheckoutService checkoutService;

    public PendingSagaSweeper(CheckoutRepository repository, CheckoutService checkoutService) {
        this.repository = repository;
        this.checkoutService = checkoutService;
    }

    @Scheduled(fixedDelayString = "${blinkut.checkout.timeout-sweep-ms:1000}")
    public void resumePending() {
        for (UUID orderId : repository.findPendingOrderIds(50)) {
            try {
                OrderRecord order = repository.findById(orderId).orElse(null);
                if (order == null || !OrderRecord.PENDING.equals(order.status())) {
                    continue;
                }
                String correlationId = repository.findCorrelationId(orderId);
                if (correlationId != null && !correlationId.isBlank()) {
                    MDC.put(CorrelationIds.MDC_KEY, correlationId);
                }
                checkoutService.resume(order);
            } catch (RuntimeException ex) {
                log.warn("Pending checkout resume failed for order {}", orderId, ex);
            } finally {
                MDC.remove(CorrelationIds.MDC_KEY);
            }
        }
    }
}
