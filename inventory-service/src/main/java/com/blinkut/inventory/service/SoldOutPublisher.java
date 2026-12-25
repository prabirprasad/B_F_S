package com.blinkut.inventory.service;

import com.blinkut.contracts.event.EventTypes;
import com.blinkut.inventory.domain.StockItem;
import com.blinkut.inventory.jdbc.InventoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class SoldOutPublisher {

    private final InventoryRepository repository;
    private final OutboxWriter outboxWriter;

    public SoldOutPublisher(InventoryRepository repository, OutboxWriter outboxWriter) {
        this.repository = repository;
        this.outboxWriter = outboxWriter;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void publish(String userId, String storeId, String productId) {
        StockItem stock = repository.findStock(storeId, productId).orElse(null);
        if (stock == null) {
            return;
        }
        String partitionKey = storeId + ":" + productId;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("storeId", storeId);
        payload.put("productId", productId);
        payload.put("userId", userId);
        payload.put("available", stock.available());
        payload.put("reserved", stock.reserved());
        payload.put("onHand", stock.onHand());
        outboxWriter.write(
                EventTypes.SOLD_OUT,
                "stock_item",
                partitionKey,
                stock.version(),
                partitionKey,
                payload
        );
    }
}
