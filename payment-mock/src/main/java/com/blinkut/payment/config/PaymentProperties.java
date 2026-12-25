package com.blinkut.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.payment")
public record PaymentProperties(
        String internalToken,
        String webhookSecret,
        String checkoutWebhookUrl,
        long delayMs,
        double failRate,
        double dropRate,
        double duplicateRate,
        long dispatcherIntervalMs,
        int maxWebhookAttempts
) {
}
