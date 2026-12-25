package com.blinkut.inventory.metrics;

import com.blinkut.inventory.jdbc.InventoryRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class InventoryMetrics {

    private final Counter reserveSuccess;
    private final Counter reserveSoldOut;

    public InventoryMetrics(MeterRegistry registry, InventoryRepository repository) {
        this.reserveSuccess = Counter.builder("blinkut.reserve.success").register(registry);
        this.reserveSoldOut = Counter.builder("blinkut.reserve.sold_out").register(registry);
        Gauge.builder("blinkut.outbox.unpublished", repository, InventoryRepository::unpublishedOutboxCount)
                .tag("service", "inventory")
                .register(registry);
        Gauge.builder("blinkut.oversell", repository, InventoryRepository::oversellCount)
                .register(registry);
    }

    public void reserveSucceeded() {
        reserveSuccess.increment();
    }

    public void reserveSoldOut() {
        reserveSoldOut.increment();
    }
}
