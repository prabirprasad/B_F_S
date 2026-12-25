package com.blinkut.catalog.consumer;

import com.blinkut.catalog.jdbc.CatalogRepository;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class CatalogConsumerHealth {

    private final KafkaListenerEndpointRegistry registry;
    private final CatalogRepository repository;

    public CatalogConsumerHealth(KafkaListenerEndpointRegistry registry, CatalogRepository repository) {
        this.registry = registry;
        this.repository = repository;
    }

    @Scheduled(fixedDelay = 2000)
    public void refresh() {
        MessageListenerContainer container = registry.getListenerContainer("catalog-inventory");
        if (container != null && !container.isRunning()) {
            repository.markConsumerUnhealthy();
        }
    }
}
