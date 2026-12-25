package com.blinkut.checkout.metrics;

import com.blinkut.checkout.jdbc.CheckoutRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

@Component
public class CheckoutMetrics {

    private final Timer checkoutLatency;
    private final Counter webhookFailures;
    private final Counter webhookAccepted;
    private final Counter confirmFailedAfterPay;

    public CheckoutMetrics(MeterRegistry registry, CheckoutRepository repository) {
        this.checkoutLatency = Timer.builder("blinkut.checkout.latency")
                .publishPercentileHistogram()
                .register(registry);
        this.webhookFailures = Counter.builder("blinkut.webhook.failures").register(registry);
        this.webhookAccepted = Counter.builder("blinkut.webhook.accepted").register(registry);
        this.confirmFailedAfterPay = Counter.builder("blinkut.checkout.confirm_failed_after_pay").register(registry);
        Gauge.builder("blinkut.outbox.unpublished", repository, CheckoutRepository::unpublishedOutboxCount)
                .tag("service", "checkout")
                .register(registry);
    }

    public Timer.Sample startCheckout() {
        return Timer.start();
    }

    public void recordCheckout(Timer.Sample sample) {
        sample.stop(checkoutLatency);
    }

    public void webhookFailed() {
        webhookFailures.increment();
    }

    public void webhookAccepted() {
        webhookAccepted.increment();
    }

    public void confirmFailedAfterPay() {
        confirmFailedAfterPay.increment();
    }
}
