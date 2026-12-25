package com.blinkut.inventory.domain;

public record StoreStock(
        String storeId,
        String name,
        double lat,
        double lng,
        int available
) {
}
