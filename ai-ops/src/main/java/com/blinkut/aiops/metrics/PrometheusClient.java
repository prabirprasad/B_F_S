package com.blinkut.aiops.metrics;

import com.blinkut.aiops.config.AiOpsProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Component
public class PrometheusClient {

    private final AiOpsProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public PrometheusClient(AiOpsProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder().build();
    }

    public QueryResult query(String promql, Instant time) {
        try {
            String uri = UriComponentsBuilder
                    .fromUriString(properties.prometheusUrl() + "/api/v1/query")
                    .queryParam("query", promql)
                    .queryParam("time", time.getEpochSecond())
                    .build(true)
                    .toUriString();
            return parse(restClient.get().uri(uri).retrieve().body(String.class), promql);
        } catch (RuntimeException ex) {
            return QueryResult.unavailable(promql, ex.getMessage());
        }
    }

    public QueryResult queryRange(String promql, Instant from, Instant to) {
        try {
            String uri = UriComponentsBuilder
                    .fromUriString(properties.prometheusUrl() + "/api/v1/query_range")
                    .queryParam("query", promql)
                    .queryParam("start", from.getEpochSecond())
                    .queryParam("end", to.getEpochSecond())
                    .queryParam("step", "15s")
                    .build(true)
                    .toUriString();
            return parse(restClient.get().uri(uri).retrieve().body(String.class), promql);
        } catch (RuntimeException ex) {
            return QueryResult.unavailable(promql, ex.getMessage());
        }
    }

    private QueryResult parse(String body, String promql) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (!"success".equals(root.path("status").asText())) {
                return QueryResult.unavailable(promql, root.path("error").asText("query failed"));
            }
            List<String> samples = new ArrayList<>();
            for (JsonNode result : root.path("data").path("result")) {
                String metric = result.path("metric").toString();
                if (result.has("value")) {
                    samples.add(metric + " = " + result.path("value").path(1).asText());
                } else if (result.has("values") && result.path("values").isArray() && !result.path("values").isEmpty()) {
                    JsonNode last = result.path("values").get(result.path("values").size() - 1);
                    samples.add(metric + " last=" + last.path(1).asText());
                }
            }
            return new QueryResult(promql, true, samples, null);
        } catch (Exception ex) {
            return QueryResult.unavailable(promql, ex.getMessage());
        }
    }

    public record QueryResult(String query, boolean available, List<String> samples, String error) {
        public static QueryResult unavailable(String query, String error) {
            return new QueryResult(query, false, List.of(), error);
        }
    }
}
