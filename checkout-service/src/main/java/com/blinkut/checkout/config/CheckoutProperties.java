package com.blinkut.checkout.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.checkout")
public record CheckoutProperties(
        String tokenSecret,
        long tokenTtlSeconds,
        String internalToken,
        String inventoryBaseUrl,
        String paymentBaseUrl,
        String webhookSecret,
        long webhookSkewSeconds,
        int paymentTimeoutSeconds,
        int unitPrice,
        long timeoutSweepMs,
        boolean outboxRelayEnabled,
        long outboxRelayIntervalMs,
        int outboxRelayBatchSize,
        String ordersTopic,
        int ordersTopicPartitions
) {
}
