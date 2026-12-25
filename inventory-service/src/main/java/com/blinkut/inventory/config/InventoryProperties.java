package com.blinkut.inventory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.inventory")
public record InventoryProperties(
        boolean evalEnabled,
        int reservationTtlSeconds,
        int reservationHoldSeconds,
        int sweeperBatchSize,
        long sweeperIntervalMs,
        String tokenSecret,
        long tokenTtlSeconds,
        String internalToken,
        boolean outboxRelayEnabled,
        long outboxRelayIntervalMs,
        int outboxRelayBatchSize,
        String inventoryTopic,
        int inventoryTopicPartitions
) {
}
