package com.blinkut.catalog.service;

import com.blinkut.catalog.config.CatalogProperties;
import com.blinkut.catalog.jdbc.CatalogRepository;
import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogProjectorTest {

    private CatalogRepository repository;
    private CatalogCache cache;
    private CatalogProjector projector;

    @BeforeEach
    void setUp() {
        repository = mock(CatalogRepository.class);
        cache = mock(CatalogCache.class);
        projector = new CatalogProjector(
                repository,
                cache,
                new CatalogProperties("secret", 3600, 2, 5, 19900, "inventory.events.v1")
        );
    }

    @Test
    void appliesNewerStockSnapshotAndInvalidatesCache() {
        EventEnvelope event = event(EventTypes.RESERVATION_CREATED, 4, 9);
        when(repository.markProcessed(event.eventId())).thenReturn(true);
        when(repository.currentVersion("store-1", "sku-1")).thenReturn(Optional.of(3L));

        assertThat(projector.apply(event)).isTrue();

        verify(repository).upsertStoreProduct("store-1", "sku-1", 9, 1, 4);
        verify(cache).invalidate("store-1");
    }

    @Test
    void ignoresDuplicateEventIds() {
        EventEnvelope event = event(EventTypes.RESERVATION_CREATED, 4, 9);
        when(repository.markProcessed(event.eventId())).thenReturn(false);

        assertThat(projector.apply(event)).isFalse();

        verify(repository, never()).upsertStoreProduct(anyString(), anyString(), anyInt(), anyInt(), anyLong());
        verify(cache, never()).invalidate(anyString());
    }

    @Test
    void ignoresStaleAggregateVersions() {
        EventEnvelope event = event(EventTypes.RESERVATION_CREATED, 4, 9);
        when(repository.markProcessed(event.eventId())).thenReturn(true);
        when(repository.currentVersion("store-1", "sku-1")).thenReturn(Optional.of(4L));

        assertThat(projector.apply(event)).isFalse();

        verify(repository, never()).upsertStoreProduct(anyString(), anyString(), anyInt(), anyInt(), anyLong());
    }

    private static EventEnvelope event(String type, long version, int available) {
        return new EventEnvelope(
                UUID.randomUUID(),
                type,
                1,
                Instant.parse("2026-12-25T14:30:00Z"),
                "corr-1",
                "corr-1",
                "reservation",
                "res-1",
                version,
                "store-1:sku-1",
                Map.of(
                        "storeId", "store-1",
                        "productId", "sku-1",
                        "available", available,
                        "reserved", 1,
                        "version", version
                )
        );
    }
}
