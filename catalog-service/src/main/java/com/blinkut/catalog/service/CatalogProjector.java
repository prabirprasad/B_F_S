package com.blinkut.catalog.service;

import com.blinkut.catalog.config.CatalogProperties;
import com.blinkut.catalog.jdbc.CatalogRepository;
import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;

@Service
public class CatalogProjector {

    private final CatalogRepository repository;
    private final CatalogCache cache;
    private final CatalogProperties properties;

    public CatalogProjector(CatalogRepository repository, CatalogCache cache, CatalogProperties properties) {
        this.repository = repository;
        this.cache = cache;
        this.properties = properties;
    }

    @Transactional
    public boolean apply(EventEnvelope event) {
        if (event == null || event.eventId() == null || event.payload() == null) {
            return false;
        }
        if (!repository.markProcessed(event.eventId())) {
            return false;
        }

        Map<String, Object> payload = event.payload();
        String storeId = stringValue(payload.get("storeId"));
        String productId = stringValue(payload.get("productId"));
        if (storeId == null || productId == null) {
            repository.markConsumerHealthy();
            return false;
        }

        repository.upsertProduct(productId, productId, properties.defaultPrice());

        boolean stockChanged = false;
        if (hasStockSnapshot(event.eventType(), payload)) {
            long version = longValue(payload.get("version"), event.aggregateVersion());
            long current = repository.currentVersion(storeId, productId).orElse(-1L);
            if (version > current) {
                repository.upsertStoreProduct(
                        storeId,
                        productId,
                        intValue(payload.get("available")),
                        intValue(payload.get("reserved")),
                        version
                );
                stockChanged = true;
            }
        }

        repository.markConsumerHealthy();
        if (stockChanged) {
            invalidateAfterCommit(storeId);
        }
        return stockChanged;
    }

    public void markUnhealthy() {
        repository.markConsumerUnhealthy();
    }

    private void invalidateAfterCommit(String storeId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cache.invalidate(storeId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache.invalidate(storeId);
            }
        });
    }

    private static boolean hasStockSnapshot(String eventType, Map<String, Object> payload) {
        if (EventTypes.RESERVATION_HELD.equals(eventType)) {
            return false;
        }
        return payload.containsKey("available") && payload.containsKey("version");
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(String.valueOf(value));
    }

    private static long longValue(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return fallback;
        }
        return Long.parseLong(String.valueOf(value));
    }
}
