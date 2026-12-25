package com.blinkut.catalog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.catalog")
public record CatalogProperties(
        String tokenSecret,
        long tokenTtlSeconds,
        int cacheTtlSeconds,
        int lagThresholdSeconds,
        int defaultPrice,
        String inventoryTopic
) {
}
