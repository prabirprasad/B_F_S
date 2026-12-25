package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record NearestStoresResponse(
        @JsonProperty("product_id") String productId,
        List<StoreOffer> stores
) {
    public record StoreOffer(
            @JsonProperty("store_id") String storeId,
            String name,
            int available,
            @JsonProperty("distance_km") double distanceKm
    ) {
    }
}
