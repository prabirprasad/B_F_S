package com.blinkut.aiops.logs;

import com.blinkut.aiops.config.AiOpsProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Read-only JSON-lines log reader. It deliberately runs outside the checkout path
 * and tolerates files/lines that are still being written or are not valid JSON.
 */
@Component
public class LogStore {
    private static final int MAX_RESULTS = 10_000;

    private final AiOpsProperties properties;
    private final ObjectMapper mapper;

    public LogStore(AiOpsProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    public List<LogEvent> query(
            Instant from,
            Instant to,
            String service,
            String contains,
            String correlationId,
            Integer minStatus
    ) {
        Path root = Path.of(properties.logDir() == null || properties.logDir().isBlank()
                ? "logs" : properties.logDir());
        if (!Files.isDirectory(root)) {
            return List.of();
        }

        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".log")
                            || path.getFileName().toString().endsWith(".json")
                            || path.getFileName().toString().endsWith(".jsonl"))
                    .flatMap(this::readLines)
                    .filter(event -> matches(event, from, to, service, contains, correlationId, minStatus))
                    .sorted(Comparator.comparing(LogEvent::timestamp,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(MAX_RESULTS)
                    .toList();
        } catch (IOException ex) {
            return List.of();
        }
    }

    private Stream<LogEvent> readLines(Path file) {
        try {
            return Files.lines(file).map(this::parse).filter(event -> event != null);
        } catch (IOException ex) {
            return Stream.empty();
        }
    }

    private LogEvent parse(String line) {
        try {
            JsonNode node = mapper.readTree(line);
            if (node == null || !node.isObject()) {
                return null;
            }
            Instant timestamp = instant(first(node, "@timestamp", "timestamp", "time"));
            String service = value(first(node, "service", "application", "app"));
            String level = value(first(node, "level", "severity"));
            String message = value(first(node, "message", "msg"));
            Integer status = integer(first(node, "status", "statusCode", "httpStatus", "http_status"));
            String path = value(first(node, "path", "request_uri", "uri", "http.path"));
            String correlationId = value(first(node, "correlationId", "correlation_id", "traceId", "trace_id"));
            return new LogEvent(timestamp, service, level, message, status, path, correlationId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean matches(LogEvent event, Instant from, Instant to, String service,
                            String contains, String correlationId, Integer minStatus) {
        if (from != null && (event.timestamp() == null || event.timestamp().isBefore(from))) return false;
        if (to != null && (event.timestamp() == null || event.timestamp().isAfter(to))) return false;
        if (service != null && !service.isBlank()
                && !containsIgnoreCase(event.service(), service)) return false;
        if (contains != null && !contains.isBlank()
                && !containsIgnoreCase(event.message(), contains)
                && !containsIgnoreCase(event.path(), contains)) return false;
        if (correlationId != null && !correlationId.isBlank()
                && !correlationId.equals(event.correlationId())) return false;
        return minStatus == null || (event.status() != null && event.status() >= minStatus);
    }

    private static JsonNode first(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && !value.isNull()) return value;
        }
        return null;
    }

    private static String value(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private static Integer integer(JsonNode node) {
        if (node == null || node.isNull()) return null;
        try { return node.isNumber() ? node.asInt() : Integer.valueOf(node.asText()); }
        catch (NumberFormatException ex) { return null; }
    }

    private static Instant instant(JsonNode node) {
        String raw = value(node);
        if (raw == null || raw.isBlank()) return null;
        try { return Instant.parse(raw); }
        catch (DateTimeParseException ex) { return null; }
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }
}
