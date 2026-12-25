package com.blinkut.gateway.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class GatewayMetrics {

    private final Counter reserveSoldOut;
    private final Counter reserveShed;
    private final Counter checkoutShed;

    public GatewayMetrics(MeterRegistry registry) {
        this.reserveSoldOut = Counter.builder("blinkut.gateway.reserve.sold_out").register(registry);
        this.reserveShed = Counter.builder("blinkut.gateway.reserve.shed").register(registry);
        this.checkoutShed = Counter.builder("blinkut.gateway.checkout.shed").register(registry);
    }

    public void reserveSoldOut() {
        reserveSoldOut.increment();
    }

    public void reserveShed() {
        reserveShed.increment();
    }

    public void checkoutShed() {
        checkoutShed.increment();
    }
}
