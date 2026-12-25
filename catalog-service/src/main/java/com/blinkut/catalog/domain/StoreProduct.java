package com.blinkut.catalog.domain;

public record StoreProduct(
        String storeId,
        String productId,
        String name,
        int price,
        int available,
        int reserved,
        long version
) {
}
