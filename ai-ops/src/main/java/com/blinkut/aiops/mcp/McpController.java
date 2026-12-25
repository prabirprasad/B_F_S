package com.blinkut.aiops.mcp;

import com.blinkut.aiops.explain.IncidentExplainer;
import com.blinkut.aiops.logs.LogEvent;
import com.blinkut.aiops.metrics.PrometheusClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
public class McpController {

    private final ObjectMapper objectMapper;
    private final IncidentExplainer explainer;
    private final PrometheusClient prometheusClient;

    public McpController(ObjectMapper objectMapper, IncidentExplainer explainer, PrometheusClient prometheusClient) {
        this.objectMapper = objectMapper;
        this.explainer = explainer;
        this.prometheusClient = prometheusClient;
    }

    @PostMapping(path = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> handle(@RequestBody JsonNode request) {
        if (request == null || request.isNull()) {
            return ResponseEntity.badRequest().body(error(null, -32600, "Invalid request"));
        }
        String method = request.path("method").asText("");
        JsonNode id = request.get("id");
        if (id == null || id.isNull()) {
            return ResponseEntity.accepted().build();
        }
        return switch (method) {
            case "initialize" -> ResponseEntity.ok(result(id, initialize()));
            case "ping" -> ResponseEntity.ok(result(id, objectMapper.createObjectNode()));
            case "tools/list" -> ResponseEntity.ok(result(id, tools()));
            case "tools/call" -> ResponseEntity.ok(result(id, call(request.path("params"))));
            default -> ResponseEntity.ok(error(id, -32601, "Method not found"));
        };
    }

    private ObjectNode initialize() {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("protocolVersion", "2024-11-05");
        ObjectNode capabilities = result.putObject("capabilities");
        capabilities.putObject("tools");
        ObjectNode serverInfo = result.putObject("serverInfo");
        serverInfo.put("name", "blinkut-ai-ops");
        serverInfo.put("version", "0.1.0");
        return result;
    }

    private ObjectNode tools() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode tools = result.putArray("tools");
        tools.add(tool(
                "explain_incident",
                "Answer a time-boxed ops question such as why checkout errors spiked at 20:03.",
                schema("question", "from", "to")
        ));
        tools.add(tool(
                "query_logs",
                "Search JSON logs by time window, service, text, correlation id, or minimum HTTP status.",
                schema("from", "to", "service", "contains", "correlationId", "minStatus")
        ));
        tools.add(tool(
                "query_metrics",
                "Run a Prometheus instant query.",
                schema("query")
        ));
        return result;
    }

    private ObjectNode call(JsonNode params) {
        String name = params.path("name").asText();
        JsonNode args = params.path("arguments");
        String text = switch (name) {
            case "explain_incident" -> explainer.explain(
                    args.path("question").asText(""),
                    textOrNull(args, "from"),
                    textOrNull(args, "to")
            ).answer();
            case "query_logs" -> write(explainer.logs(
                    parseInstant(textOrNull(args, "from")),
                    parseInstant(textOrNull(args, "to")),
                    textOrNull(args, "service"),
                    textOrNull(args, "contains"),
                    textOrNull(args, "correlationId"),
                    args.hasNonNull("minStatus") ? args.path("minStatus").asInt() : null
            ));
            case "query_metrics" -> write(prometheusClient.query(args.path("query").asText(), Instant.now()));
            default -> "Unknown tool: " + name;
        };
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode content = result.putArray("content");
        ObjectNode item = content.addObject();
        item.put("type", "text");
        item.put("text", text);
        result.put("isError", name == null || name.isBlank() || text.startsWith("Unknown tool:"));
        return result;
    }

    private ObjectNode tool(String name, String description, ObjectNode schema) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", schema);
        return tool;
    }

    private ObjectNode schema(String... fields) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        for (String field : fields) {
            properties.putObject(field).put("type", field.equals("minStatus") ? "integer" : "string");
        }
        return schema;
    }

    private ObjectNode result(JsonNode id, JsonNode result) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("jsonrpc", "2.0");
        body.set("id", id);
        body.set("result", result);
        return body;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("jsonrpc", "2.0");
        if (id != null) {
            body.set("id", id);
        }
        ObjectNode error = body.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return body;
    }

    private String write(Object value) {
        try {
            if (value instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof LogEvent) {
                return objectMapper.writeValueAsString(value);
            }
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return String.valueOf(value);
        }
    }

    private static String textOrNull(JsonNode args, String field) {
        if (args == null || !args.hasNonNull(field)) {
            return null;
        }
        String value = args.path(field).asText();
        return value == null || value.isBlank() ? null : value;
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Instant.parse(raw);
    }
}
