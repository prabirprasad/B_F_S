package com.blinkut.notify.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.notify")
public record NotifyProperties(
        String internalToken,
        String checkoutTopic,
        String inventoryTopic,
        String dlqTopic,
        int maxAttempts,
        long retrySweepMs,
        boolean failSend
) {
}
