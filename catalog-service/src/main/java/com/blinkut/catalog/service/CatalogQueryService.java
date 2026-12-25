package com.blinkut.catalog.service;

import com.blinkut.catalog.config.CatalogProperties;
import com.blinkut.catalog.consumer.CatalogLagTracker;
import com.blinkut.catalog.domain.StoreProduct;
import com.blinkut.catalog.jdbc.CatalogRepository;
import com.blinkut.contracts.api.StoreProductsResponse;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class CatalogQueryService {

    private final CatalogRepository repository;
    private final CatalogCache cache;
    private final CatalogProperties properties;
    private final CatalogLagTracker lagTracker;
    private final ConcurrentHashMap<String, Object> storeLocks = new ConcurrentHashMap<>();

    public CatalogQueryService(
            CatalogRepository repository,
            CatalogCache cache,
            CatalogProperties properties,
            CatalogLagTracker lagTracker
    ) {
        this.repository = repository;
        this.cache = cache;
        this.properties = properties;
        this.lagTracker = lagTracker;
    }

    private boolean projectionLagging() {
        return repository.isProjectionLagging(properties.lagThresholdSeconds())
                || lagTracker.recordsLagMax() > 0;
    }

    public StoreProductsResponse getStoreProducts(String storeId) {
        return cache.get(storeId)
                .map(this::withCurrentStockStatus)
                .orElseGet(() -> loadAndCache(storeId));
    }

    private StoreProductsResponse withCurrentStockStatus(StoreProductsResponse cached) {
        boolean lagging = projectionLagging();
        String stockStatus = lagging ? "APPROXIMATE" : "FRESH";
        return new StoreProductsResponse(
                cached.storeId(),
                cached.products().stream()
                        .map(product -> new StoreProductsResponse.ProductView(
                                product.productId(),
                                product.name(),
                                product.price(),
                                product.available(),
                                stockStatus
                        ))
                        .toList()
        );
    }

    private StoreProductsResponse loadAndCache(String storeId) {
        Object lock = storeLocks.computeIfAbsent(storeId, key -> new Object());
        synchronized (lock) {
            return cache.get(storeId).orElseGet(() -> {
                StoreProductsResponse response = fromDatabase(storeId);
                cache.put(storeId, response);
                return response;
            });
        }
    }

    private StoreProductsResponse fromDatabase(String storeId) {
        boolean lagging = projectionLagging();
        String stockStatus = lagging ? "APPROXIMATE" : "FRESH";
        List<StoreProductsResponse.ProductView> products = repository.findByStore(storeId).stream()
                .map(product -> toView(product, stockStatus))
                .toList();
        return new StoreProductsResponse(storeId, products);
    }

    private static StoreProductsResponse.ProductView toView(StoreProduct product, String stockStatus) {
        return new StoreProductsResponse.ProductView(
                product.productId(),
                product.name(),
                product.price(),
                product.available(),
                stockStatus
        );
    }
}
