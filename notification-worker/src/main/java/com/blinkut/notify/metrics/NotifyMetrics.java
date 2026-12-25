package com.blinkut.notify.metrics;

import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.notify.jdbc.NotifyRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

@Component
public class NotifyMetrics {

    private final Counter sent;
    private final Counter failed;
    private final Counter dead;
    private final Counter consumeErrors;
    private final Timer consumeLatency;

    public NotifyMetrics(MeterRegistry registry, NotifyRepository repository) {
        this.sent = Counter.builder("blinkut.notify.sent").register(registry);
        this.failed = Counter.builder("blinkut.notify.failed").register(registry);
        this.dead = Counter.builder("blinkut.notify.dead").register(registry);
        this.consumeErrors = Counter.builder("blinkut.notify.consume.errors").register(registry);
        this.consumeLatency = Timer.builder("blinkut.notify.consume")
                .publishPercentileHistogram()
                .register(registry);
        Gauge.builder("blinkut.notify.dead.current", repository, repo -> repo.countByStatus(NotificationRecord.DEAD))
                .register(registry);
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

    public void sent() {
        sent.increment();
    }

    public void failed() {
        failed.increment();
    }

    public void dead() {
        dead.increment();
    }
}
