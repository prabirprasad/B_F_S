package com.blinkut.catalog.service;

import com.blinkut.catalog.config.CatalogProperties;
import com.blinkut.contracts.api.StoreProductsResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
public class CatalogCache {

    private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final CatalogProperties properties;

    public CatalogCache(StringRedisTemplate redis, ObjectMapper objectMapper, CatalogProperties properties) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public Optional<StoreProductsResponse> get(String storeId) {
        try {
            String json = redis.opsForValue().get(key(storeId));
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, StoreProductsResponse.class));
        } catch (Exception ex) {
            log.warn("Catalog cache read failed for store {}", storeId, ex);
            return Optional.empty();
        }
    }

    public void put(String storeId, StoreProductsResponse response) {
        try {
            redis.opsForValue().set(
                    key(storeId),
                    objectMapper.writeValueAsString(response),
                    Duration.ofSeconds(properties.cacheTtlSeconds())
            );
        } catch (JsonProcessingException ex) {
            log.warn("Catalog cache write serialization failed for store {}", storeId, ex);
        } catch (RuntimeException ex) {
            log.warn("Catalog cache write failed for store {}", storeId, ex);
        }
    }

    public void invalidate(String storeId) {
        try {
            redis.delete(key(storeId));
        } catch (RuntimeException ex) {
            log.warn("Catalog cache invalidation failed for store {}", storeId, ex);
        }
    }

    static String key(String storeId) {
        return "catalog:store:" + storeId + ":products";
    }
}
