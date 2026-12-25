package com.blinkut.catalog.consumer;

import com.blinkut.catalog.jdbc.CatalogRepository;
import org.apache.kafka.common.Metric;
import org.apache.kafka.common.MetricName;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@EnableScheduling
public class CatalogConsumerHealth {

    private final KafkaListenerEndpointRegistry registry;
    private final CatalogRepository repository;
    private final CatalogLagTracker lagTracker;

    public CatalogConsumerHealth(
            KafkaListenerEndpointRegistry registry,
            CatalogRepository repository,
            CatalogLagTracker lagTracker
    ) {
        this.registry = registry;
        this.repository = repository;
        this.lagTracker = lagTracker;
    }

    @Scheduled(fixedDelay = 2000)
    public void refresh() {
        MessageListenerContainer container = registry.getListenerContainer("catalog-inventory");
        if (container != null && !container.isRunning()) {
            repository.markConsumerUnhealthy();
            return;
        }
        lagTracker.setRecordsLagMax(recordsLagMax(container));
    }

    private static long recordsLagMax(MessageListenerContainer container) {
        if (container == null) {
            return 0;
        }
        long max = 0;
        for (Map<MetricName, ? extends Metric> metrics : container.metrics().values()) {
            for (Map.Entry<MetricName, ? extends Metric> entry : metrics.entrySet()) {
                if (!"records-lag-max".equals(entry.getKey().name())) {
                    continue;
                }
                Object value = entry.getValue().metricValue();
                if (value instanceof Number number && Double.isFinite(number.doubleValue())) {
                    max = Math.max(max, Math.round(number.doubleValue()));
                }
            }
        }
        return max;
    }
}
