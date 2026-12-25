package com.blinkut.aiops.mcp;

import com.blinkut.aiops.config.AiOpsProperties;
import com.blinkut.aiops.explain.IncidentExplainer;
import com.blinkut.aiops.explain.TimeWindowParser;
import com.blinkut.aiops.logs.LogStore;
import com.blinkut.aiops.metrics.PrometheusClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class McpControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void listsToolsAndExplainsIncident() throws Exception {
        AiOpsProperties properties = new AiOpsProperties("logs", "http://localhost:9090", "UTC");
        LogStore logStore = new LogStore(properties, mapper);
        PrometheusClient prometheus = new PrometheusClient(properties, mapper);
        Clock clock = Clock.fixed(Instant.parse("2026-12-25T15:10:00Z"), ZoneOffset.UTC);
        IncidentExplainer explainer = new IncidentExplainer(logStore, prometheus, new TimeWindowParser(clock));
        McpController controller = new McpController(mapper, explainer, prometheus);

        JsonNode listRequest = mapper.readTree("""
                {"jsonrpc":"2.0","id":1,"method":"tools/list"}
                """);
        ResponseEntity<JsonNode> listed = controller.handle(listRequest);
        assertThat(listed.getBody().path("result").path("tools").toString()).contains("explain_incident");

        JsonNode callRequest = mapper.readTree("""
                {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"explain_incident","arguments":{"question":"why did checkout errors spike at 20:03?"}}}
                """);
        ResponseEntity<JsonNode> called = controller.handle(callRequest);
        assertThat(called.getBody().path("result").path("content").get(0).path("text").asText())
                .contains("20:03")
                .contains("does not sit on the reserve path");
    }
}
