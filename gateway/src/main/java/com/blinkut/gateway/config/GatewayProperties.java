package com.blinkut.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.gateway")
public record GatewayProperties(
        boolean evalEnabled,
        String evalAdminToken,
        String tokenSecret,
        long tokenTtlSeconds,
        String internalToken,
        String inventoryBaseUrl,
        String checkoutBaseUrl,
        String catalogBaseUrl,
        int connectTimeoutMs,
        int catalogReadTimeoutMs,
        int inventoryReadTimeoutMs,
        int checkoutReadTimeoutMs,
        int userRateLimitPerSecond,
        int ipRateLimitPerSecond,
        int catalogUserRateLimitPerSecond,
        boolean waitingRoomEnabled,
        int waitingRoomAdmitPerSecond,
        String flashProductIds,
        int inventoryBulkhead,
        int checkoutBulkhead,
        int catalogBulkhead,
        int outboxLagThreshold,
        long outboxPollMs,
        int retryAfterSeconds
) {
    public boolean isFlashProduct(String productId) {
        if (flashProductIds == null || flashProductIds.isBlank()) {
            return true;
        }
        for (String candidate : flashProductIds.split(",")) {
            if (productId.equals(candidate.trim())) {
                return true;
            }
        }
        return false;
    }
}
