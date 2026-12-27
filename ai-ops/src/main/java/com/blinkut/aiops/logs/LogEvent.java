package com.blinkut.aiops.logs;

import java.time.Instant;
import java.util.Locale;

/** Normalized view of one structured application log entry. */
public record LogEvent(
        Instant timestamp,
        String service,
        String level,
        String message,
        Integer status,
        String path,
        String correlationId
) {
    public boolean error() {
        String normalized = level == null ? "" : level.toUpperCase(Locale.ROOT);
        return (status != null && status >= 400)
                || normalized.equals("WARN")
                || normalized.equals("ERROR")
                || normalized.equals("FATAL");
    }
}
