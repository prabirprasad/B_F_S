package com.blinkut.inventory.domain;

public record StockItem(
        String storeId,
        String productId,
        int onHand,
        int reserved,
        int available,
        long version
) {
}
