package com.blinkut.aiops.explain;

import com.blinkut.aiops.logs.LogEvent;
import com.blinkut.aiops.logs.LogStore;
import com.blinkut.aiops.metrics.PrometheusClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class IncidentExplainer {

    private final LogStore logStore;
    private final PrometheusClient prometheusClient;
    private final TimeWindowParser timeWindowParser;

    public IncidentExplainer(LogStore logStore, PrometheusClient prometheusClient, TimeWindowParser timeWindowParser) {
        this.logStore = logStore;
        this.prometheusClient = prometheusClient;
        this.timeWindowParser = timeWindowParser;
    }

    public Explanation explain(String question, String from, String to) {
        TimeWindow window = timeWindowParser.parse(question, from, to);
        List<LogEvent> events = logStore.query(window.from(), window.to(), null, null, null, null);
        List<LogEvent> errors = events.stream().filter(LogEvent::error).toList();
        Map<String, Long> byStatus = errors.stream()
                .filter(event -> event.status() != null)
                .collect(Collectors.groupingBy(event -> String.valueOf(event.status()), LinkedHashMap::new, Collectors.counting()));
        Map<String, Long> byPath = errors.stream()
                .filter(event -> event.path() != null)
                .collect(Collectors.groupingBy(LogEvent::path, LinkedHashMap::new, Collectors.counting()));
        List<String> correlationIds = errors.stream()
                .map(LogEvent::correlationId)
                .filter(id -> id != null && !id.isBlank() && !"null".equals(id))
                .distinct()
                .limit(8)
                .toList();

        long checkoutErrors = errors.stream().filter(this::checkoutRelated).count();
        long webhookErrors = events.stream().filter(this::webhookRelated).filter(LogEvent::error).count();
        long shed = events.stream().filter(event -> event.status() != null && event.status() == 429).count();
        long soldOut = events.stream().filter(event -> event.status() != null && event.status() == 409).count();
        long serverErrors = events.stream().filter(event -> event.status() != null && event.status() >= 500).count();

        List<PrometheusClient.QueryResult> metrics = List.of(
                prometheusClient.queryRange("sum(rate(http_server_requests_seconds_count{status=~\"5..\"}[1m]))", window.from(), window.to()),
                prometheusClient.queryRange("sum(rate(blinkut_webhook_failures_total[1m]))", window.from(), window.to()),
                prometheusClient.queryRange("sum(rate(blinkut_gateway_reserve_shed_total[1m]))", window.from(), window.to()),
                prometheusClient.queryRange("histogram_quantile(0.95, sum(rate(blinkut_checkout_latency_seconds_bucket[1m])) by (le))", window.from(), window.to()),
                prometheusClient.query("blinkut_outbox_unpublished", window.to()),
                prometheusClient.query("blinkut_oversell", window.to()),
                prometheusClient.query("blinkut_catalog_consumer_lag_seconds", window.to())
        );

        String answer = buildAnswer(
                question,
                window,
                events.size(),
                errors.size(),
                checkoutErrors,
                webhookErrors,
                shed,
                soldOut,
                serverErrors,
                byStatus,
                byPath,
                correlationIds,
                metrics
        );
        return new Explanation(question, window, answer, events.size(), errors.size(), correlationIds, metrics);
    }

    public List<LogEvent> logs(Instant from, Instant to, String service, String contains, String correlationId, Integer minStatus) {
        return logStore.query(from, to, service, contains, correlationId, minStatus);
    }

    private boolean checkoutRelated(LogEvent event) {
        String path = event.path() == null ? "" : event.path();
        String message = event.message() == null ? "" : event.message().toLowerCase(Locale.ROOT);
        return path.contains("/api/checkout")
                || path.contains("/api/orders")
                || path.contains("/api/payments/webhook")
                || message.contains("checkout")
                || message.contains("webhook");
    }

    private boolean webhookRelated(LogEvent event) {
        String path = event.path() == null ? "" : event.path();
        String message = event.message() == null ? "" : event.message().toLowerCase(Locale.ROOT);
        return path.contains("/api/payments/webhook") || message.contains("webhook");
    }

    private String buildAnswer(
            String question,
            TimeWindow window,
            int eventCount,
            int errorCount,
            long checkoutErrors,
            long webhookErrors,
            long shed,
            long soldOut,
            long serverErrors,
            Map<String, Long> byStatus,
            Map<String, Long> byPath,
            List<String> correlationIds,
            List<PrometheusClient.QueryResult> metrics
    ) {
        StringBuilder answer = new StringBuilder();
        answer.append("Question: ").append(question == null ? "" : question).append('\n');
        answer.append("Window: ").append(window.label())
                .append(" (").append(window.from()).append(" to ").append(window.to()).append(")\n");
        if (eventCount == 0) {
            answer.append("No JSON logs were found in that window. Confirm the services are writing to the log directory.\n");
        } else if (errorCount == 0) {
            answer.append("Logs in that window show no HTTP 4xx/5xx or WARN/ERROR lines.\n");
        } else {
            answer.append("Found ").append(errorCount).append(" error lines out of ").append(eventCount).append(" log lines.\n");
            if (checkoutErrors > 0) {
                answer.append("Checkout-related errors: ").append(checkoutErrors).append(".\n");
            }
            if (serverErrors > 0) {
                answer.append("HTTP 5xx responses: ").append(serverErrors).append(". Checkout or a dependency failed rather than sold out.\n");
            }
            if (webhookErrors > 0) {
                answer.append("Payment webhook failures: ").append(webhookErrors)
                        .append(". Bad signatures, unknown payments, or checkout webhook errors can stall confirmation.\n");
            }
            if (shed > 0) {
                answer.append("Gateway shed ").append(shed)
                        .append(" calls with 429. Rate limits, waiting room, bulkheads, or outbox backpressure can raise checkout errors.\n");
            }
            if (soldOut > 0) {
                answer.append("Sold-out 409 responses: ").append(soldOut).append(". Those are expected when stock is gone.\n");
            }
            if (!byStatus.isEmpty()) {
                answer.append("Status counts: ").append(byStatus).append('\n');
            }
            if (!byPath.isEmpty()) {
                answer.append("Error paths: ").append(byPath).append('\n');
            }
            if (!correlationIds.isEmpty()) {
                answer.append("Sample correlation ids: ").append(String.join(", ", correlationIds)).append('\n');
            }
        }
        List<String> metricLines = new ArrayList<>();
        for (PrometheusClient.QueryResult metric : metrics) {
            if (!metric.available()) {
                metricLines.add(metric.query() + " unavailable (" + metric.error() + ")");
            } else if (metric.samples().isEmpty()) {
                metricLines.add(metric.query() + " returned no samples");
            } else {
                metricLines.add(metric.query() + " -> " + String.join("; ", metric.samples()));
            }
        }
        answer.append("Metrics:\n");
        for (String line : metricLines) {
            answer.append("- ").append(line).append('\n');
        }
        answer.append("This copilot only reads logs and metrics. It does not sit on the reserve path.");
        return answer.toString();
    }

    public record Explanation(
            String question,
            TimeWindow window,
            String answer,
            int logLines,
            int errorLines,
            List<String> correlationIds,
            List<PrometheusClient.QueryResult> metrics
    ) {
    }
}
