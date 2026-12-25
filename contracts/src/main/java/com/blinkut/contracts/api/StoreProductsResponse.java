package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record StoreProductsResponse(
        @JsonProperty("store_id") String storeId,
        List<ProductView> products
) {
    public record ProductView(
            @JsonProperty("product_id") String productId,
            String name,
            int price,
            int available,
            @JsonProperty("stock_status") String stockStatus
    ) {
    }
}
