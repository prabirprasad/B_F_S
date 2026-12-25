package com.blinkut.gateway.limit;

import com.blinkut.contracts.api.StoreProductsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class SoldOutHints {

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public SoldOutHints(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public boolean soldOut(String storeId, String productId) {
        try {
            String json = redis.opsForValue().get("catalog:store:" + storeId + ":products");
            if (json == null || json.isBlank()) {
                return false;
            }
            StoreProductsResponse response = objectMapper.readValue(json, StoreProductsResponse.class);
            if (response.products() == null) {
                return false;
            }
            return response.products().stream()
                    .anyMatch(product -> productId.equals(product.productId())
                            && product.available() <= 0
                            && "FRESH".equals(product.stockStatus()));
        } catch (Exception ex) {
            return false;
        }
    }
}
