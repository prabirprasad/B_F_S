package com.blinkut.aiops.api;

import com.blinkut.aiops.explain.IncidentExplainer;
import com.blinkut.aiops.logs.LogEvent;
import com.blinkut.aiops.metrics.PrometheusClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "AI ops")
public class OpsController {

    private final IncidentExplainer explainer;
    private final PrometheusClient prometheusClient;

    public OpsController(IncidentExplainer explainer, PrometheusClient prometheusClient) {
        this.explainer = explainer;
        this.prometheusClient = prometheusClient;
    }

    @PostMapping("/api/ops/ask")
    @Operation(summary = "Answer a time-boxed ops question from logs and metrics")
    public IncidentExplainer.Explanation ask(@RequestBody AskRequest request) {
        return explainer.explain(request.question(), request.from(), request.to());
    }

    @GetMapping("/api/ops/logs")
    @Operation(summary = "Query JSON logs by time, service, correlation id, or status")
    public List<LogEvent> logs(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String contains,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Integer minStatus
    ) {
        return explainer.logs(parse(from), parse(to), service, contains, correlationId, minStatus);
    }

    @GetMapping("/api/ops/metrics")
    @Operation(summary = "Run a Prometheus instant query")
    public PrometheusClient.QueryResult metrics(@RequestParam String query) {
        return prometheusClient.query(query, Instant.now());
    }

    @GetMapping("/api/ops/health")
    @Operation(summary = "Copilot is read-only and off the reserve path")
    public Map<String, String> health() {
        return Map.of("status", "ok", "role", "read-only");
    }

    private static Instant parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Instant.parse(raw);
    }

    public record AskRequest(String question, String from, String to) {
    }
}
