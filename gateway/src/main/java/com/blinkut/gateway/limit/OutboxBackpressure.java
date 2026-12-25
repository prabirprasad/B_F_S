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
        BackendPressure inventory = pressure(properties.inventoryBaseUrl());
        BackendPressure checkout = pressure(properties.checkoutBaseUrl());
        if (inventory.unknown() || checkout.unknown()) {
            return;
        }
        boolean lagging = inventory.unpublished() > properties.outboxLagThreshold()
                || checkout.unpublished() > properties.outboxLagThreshold()
                || inventory.poolWaiting() > 0
                || checkout.poolWaiting() > 0;
        shedding.set(lagging);
        if (lagging) {
            log.warn(
                    "Shedding reserve/checkout because of backpressure inventoryLag={} checkoutLag={} inventoryPoolWait={} checkoutPoolWait={}",
                    inventory.unpublished(),
                    checkout.unpublished(),
                    inventory.poolWaiting(),
                    checkout.poolWaiting()
            );
        }
    }

    private BackendPressure pressure(String baseUrl) {
        try {
            Map<?, ?> body = restClient.get()
                    .uri(baseUrl + "/internal/outbox")
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .retrieve()
                    .body(Map.class);
            if (body == null || body.get("unpublished") == null) {
                return BackendPressure.missing();
            }
            int unpublished = Integer.parseInt(body.get("unpublished").toString());
            int poolWaiting = body.get("poolWaiting") == null
                    ? 0
                    : Integer.parseInt(body.get("poolWaiting").toString());
            return new BackendPressure(unpublished, poolWaiting, false);
        } catch (RuntimeException ex) {
            return BackendPressure.missing();
        }
    }

    private record BackendPressure(int unpublished, int poolWaiting, boolean unknown) {
        static BackendPressure missing() {
            return new BackendPressure(-1, 0, true);
        }
    }
}
