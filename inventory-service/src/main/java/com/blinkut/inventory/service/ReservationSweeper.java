package com.blinkut.inventory.service;

import com.blinkut.inventory.config.InventoryProperties;
import com.blinkut.inventory.jdbc.InventoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class ReservationSweeper {

    private static final Logger log = LoggerFactory.getLogger(ReservationSweeper.class);

    private final InventoryRepository repository;
    private final InventoryService inventoryService;
    private final InventoryProperties properties;

    public ReservationSweeper(
            InventoryRepository repository,
            InventoryService inventoryService,
            InventoryProperties properties
    ) {
        this.repository = repository;
        this.inventoryService = inventoryService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${blinkut.inventory.sweeper-interval-ms:1000}")
    public void sweep() {
        for (UUID reservationId : repository.findExpiredReservationIds(properties.sweeperBatchSize())) {
            String correlationId = repository.findReservationCorrelation(reservationId);
            if (correlationId != null && !correlationId.isBlank()) {
                MDC.put(CorrelationIds.MDC_KEY, correlationId);
            }
            try {
                inventoryService.expireIfNeeded(reservationId);
            } catch (RuntimeException ex) {
                log.warn("Failed to expire reservation {}", reservationId, ex);
            } finally {
                MDC.remove(CorrelationIds.MDC_KEY);
            }
        }
    }
}
