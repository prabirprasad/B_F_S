package com.blinkut.gateway.limit;

import com.blinkut.gateway.config.GatewayProperties;
import com.blinkut.platform.auth.InternalAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class OutboxBackpressure {

    private static final Logger log = LoggerFactory.getLogger(OutboxBackpressure.class);

    private final GatewayProperties properties;
    private final RestClient restClient;
    private final AtomicBoolean shedding = new AtomicBoolean(false);

    public OutboxBackpressure(GatewayProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(200));
        factory.setReadTimeout(Duration.ofMillis(500));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public boolean shedding() {
        return shedding.get();
    }

    @Scheduled(fixedDelayString = "${blinkut.gateway.outbox-poll-ms:1000}")
    public void poll() {
        int inventoryLag = unpublished(properties.inventoryBaseUrl());
        int checkoutLag = unpublished(properties.checkoutBaseUrl());
        if (inventoryLag < 0 || checkoutLag < 0) {
            return;
        }
        boolean lagging = inventoryLag > properties.outboxLagThreshold()
                || checkoutLag > properties.outboxLagThreshold();
        shedding.set(lagging);
        if (lagging) {
            log.warn("Shedding reserve/checkout because outbox lag inventory={} checkout={}", inventoryLag, checkoutLag);
        }
    }

    private int unpublished(String baseUrl) {
        try {
            Map<?, ?> body = restClient.get()
                    .uri(baseUrl + "/internal/outbox")
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .retrieve()
                    .body(Map.class);
            if (body == null || body.get("unpublished") == null) {
                return -1;
            }
            return Integer.parseInt(body.get("unpublished").toString());
        } catch (RuntimeException ex) {
            return -1;
        }
    }
}
