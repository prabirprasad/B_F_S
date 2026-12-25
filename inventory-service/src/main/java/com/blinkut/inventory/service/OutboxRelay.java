package com.blinkut.inventory.service;

import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.domain.OutboxRecord;
import com.blinkut.inventory.jdbc.InventoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

@Component
@ConditionalOnProperty(prefix = "blinkut.inventory", name = "outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final InventoryRepository repository;
    private final OutboxPublisher publisher;
    private final InventoryProperties properties;
    private final TransactionTemplate transactionTemplate;

    public OutboxRelay(
            InventoryRepository repository,
            OutboxPublisher publisher,
            InventoryProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.publisher = publisher;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${blinkut.inventory.outbox-relay-interval-ms:100}")
    public void publishUnpublished() {
        try {
            relayUnpublishedBatch();
        } catch (RuntimeException ex) {
            log.warn("Outbox relay batch failed; unpublished rows will retry", ex);
        }
    }

    public int relayUnpublishedBatch() {
        Integer published = transactionTemplate.execute(status -> {
            if (!repository.tryOutboxRelayLock()) {
                return 0;
            }
            List<OutboxRecord> rows = repository.lockUnpublishedOutbox(properties.outboxRelayBatchSize());
            for (OutboxRecord row : rows) {
                publisher.publish(row);
                repository.markOutboxPublished(row.id());
            }
            return rows.size();
        });
        return published == null ? 0 : published;
    }

    public int replayAll() {
        int replayed = 0;
        long afterId = 0;
        while (true) {
            ReplayBatch batch = replayBatch(afterId);
            if (batch.count() == 0) {
                return replayed;
            }
            replayed += batch.count();
            afterId = batch.lastId();
        }
    }

    private ReplayBatch replayBatch(long afterId) {
        ReplayBatch batch = transactionTemplate.execute(status -> {
            if (!repository.tryOutboxRelayLock()) {
                return new ReplayBatch(0, afterId);
            }
            List<OutboxRecord> rows = repository.lockAllOutbox(properties.outboxRelayBatchSize(), afterId);
            if (rows.isEmpty()) {
                return new ReplayBatch(0, afterId);
            }
            for (OutboxRecord row : rows) {
                publisher.publish(row);
                repository.markOutboxPublished(row.id());
            }
            return new ReplayBatch(rows.size(), rows.get(rows.size() - 1).id());
        });
        return batch == null ? new ReplayBatch(0, afterId) : batch;
    }

    private record ReplayBatch(int count, long lastId) {
    }
}
