package com.blinkut.inventory.service;

import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.domain.OutboxRecord;
import com.blinkut.inventory.jdbc.InventoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayTest {

    private InventoryRepository repository;
    private OutboxPublisher publisher;
    private OutboxRelay relay;

    @BeforeEach
    void setUp() {
        repository = mock(InventoryRepository.class);
        publisher = mock(OutboxPublisher.class);
        InventoryProperties properties = new InventoryProperties(
                true, 300, 900, 100, 1000,
                "secret", 3600, "internal",
                true, 100, 100, "inventory.events.v1", 12
        );
        relay = new OutboxRelay(repository, publisher, properties, passthroughTransactionManager());
    }

    @Test
    void publishesUnpublishedRowsAndMarksThemAfterAck() {
        OutboxRecord row = row(11);
        when(repository.tryOutboxRelayLock()).thenReturn(true);
        when(repository.lockUnpublishedOutbox(100)).thenReturn(List.of(row));

        assertThat(relay.relayUnpublishedBatch()).isEqualTo(1);

        verify(publisher).publish(row);
        verify(repository).markOutboxPublished(11);
    }

    @Test
    void doesNotMarkPublishedWhenBrokerAckFails() {
        OutboxRecord row = row(12);
        when(repository.tryOutboxRelayLock()).thenReturn(true);
        when(repository.lockUnpublishedOutbox(100)).thenReturn(List.of(row));
        doThrow(new IllegalStateException("broker down")).when(publisher).publish(row);

        assertThatThrownBy(() -> relay.relayUnpublishedBatch())
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).markOutboxPublished(anyLong());
    }

    @Test
    void skipsWhenAnotherRelayHoldsTheLock() {
        when(repository.tryOutboxRelayLock()).thenReturn(false);

        assertThat(relay.relayUnpublishedBatch()).isZero();
        verify(repository, never()).lockUnpublishedOutbox(anyInt());
        verify(publisher, never()).publish(any());
    }

    private static OutboxRecord row(long id) {
        return new OutboxRecord(id, UUID.randomUUID(), "inventory.reservation-created", "store-1:sku-1", "{}");
    }

    private static PlatformTransactionManager passthroughTransactionManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }
}
