package com.blinkut.catalog.metrics;

import com.blinkut.catalog.jdbc.CatalogRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Component
public class CatalogMetrics {

    private final Timer consumeLatency;
    private final Counter consumeErrors;

    public CatalogMetrics(MeterRegistry registry, CatalogRepository repository) {
        Gauge.builder("blinkut.catalog.consumer.lag.seconds", repository, CatalogMetrics::lagSeconds)
                .register(registry);
        this.consumeLatency = Timer.builder("blinkut.catalog.consume")
                .publishPercentileHistogram()
                .register(registry);
        this.consumeErrors = Counter.builder("blinkut.catalog.consume.errors").register(registry);
    }

    public Timer.Sample startConsume() {
        return Timer.start();
    }

    public void recordConsume(Timer.Sample sample) {
        sample.stop(consumeLatency);
    }

    public void consumeFailed() {
        consumeErrors.increment();
    }

    private static double lagSeconds(CatalogRepository repository) {
        return repository.lastEventAt()
                .map(last -> (double) Math.max(Duration.between(last, Instant.now()).toSeconds(), 0))
                .orElse(0.0);
    }
}
