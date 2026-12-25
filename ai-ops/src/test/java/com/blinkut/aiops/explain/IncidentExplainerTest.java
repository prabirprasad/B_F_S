package com.blinkut.aiops.explain;

import com.blinkut.aiops.config.AiOpsProperties;
import com.blinkut.aiops.logs.LogStore;
import com.blinkut.aiops.metrics.PrometheusClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class IncidentExplainerTest {

    @TempDir
    Path logDir;

    @Test
    void explainsCheckoutSpikeFromLogs() throws Exception {
        Files.writeString(logDir.resolve("gateway.log"), """
                {"@timestamp":"2026-12-25T14:33:04Z","level":"INFO","service":"gateway","correlationId":"corr-checkout-1","message":"http method=POST path=/api/checkout status=500 durationMs=18 correlationId=corr-checkout-1"}
                {"@timestamp":"2026-12-25T14:33:08Z","level":"INFO","service":"gateway","correlationId":"corr-checkout-2","message":"http method=POST path=/api/checkout status=429 durationMs=3 correlationId=corr-checkout-2"}
                {"@timestamp":"2026-12-25T14:33:11Z","level":"INFO","service":"gateway","correlationId":"corr-ok","message":"http method=GET path=/api/stores/store-1/products status=200 durationMs=4 correlationId=corr-ok"}
                {"@timestamp":"2026-12-25T14:20:00Z","level":"INFO","service":"gateway","correlationId":"old","message":"http method=POST path=/api/checkout status=500 durationMs=9 correlationId=old"}
                """, StandardCharsets.UTF_8);
        Files.writeString(logDir.resolve("checkout-service.log"), """
                {"@timestamp":"2026-12-25T14:33:05Z","level":"WARN","service":"checkout-service","correlationId":"corr-checkout-1","message":"Webhook delivery failed for payment pay-1 with status 500"}
                """, StandardCharsets.UTF_8);

        AiOpsProperties properties = new AiOpsProperties(logDir.toString(), "http://localhost:9090", "UTC");
        ObjectMapper mapper = new ObjectMapper();
        LogStore logStore = new LogStore(properties, mapper);
        PrometheusClient prometheus = new PrometheusClient(properties, mapper) {
            @Override
            public QueryResult query(String promql, Instant time) {
                return QueryResult.unavailable(promql, "test");
            }

            @Override
            public QueryResult queryRange(String promql, Instant from, Instant to) {
                return QueryResult.unavailable(promql, "test");
            }
        };
        Clock clock = Clock.fixed(Instant.parse("2026-12-25T15:10:00Z"), ZoneOffset.UTC);
        IncidentExplainer explainer = new IncidentExplainer(logStore, prometheus, new TimeWindowParser(clock));

        IncidentExplainer.Explanation explanation = explainer.explain(
                "why did checkout errors spike at 14:33?",
                null,
                null
        );

        assertThat(explanation.errorLines()).isGreaterThanOrEqualTo(3);
        assertThat(explanation.correlationIds()).contains("corr-checkout-1", "corr-checkout-2");
        assertThat(explanation.answer())
                .contains("14:33")
                .contains("Checkout-related errors")
                .contains("HTTP 5xx")
                .contains("429")
                .contains("corr-checkout-1")
                .doesNotContain("corr-ok")
                .contains("does not sit on the reserve path");
        assertThat(explanation.answer()).doesNotContain("\"correlationId\":\"old\"");
    }
}
