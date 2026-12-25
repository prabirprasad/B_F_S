package com.blinkut.aiops.explain;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TimeWindowParser {

    private static final Pattern CLOCK_TIME = Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b");
    private static final Pattern ISO_INSTANT = Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2})?Z?\\b");

    private final Clock clock;

    public TimeWindowParser(Clock clock) {
        this.clock = clock;
    }

    public TimeWindow parse(String question, String fromRaw, String toRaw) {
        Instant from = parseInstant(fromRaw);
        Instant to = parseInstant(toRaw);
        if (from != null && to != null) {
            return new TimeWindow(from, to, from + " to " + to);
        }
        if (question != null) {
            Matcher iso = ISO_INSTANT.matcher(question);
            if (iso.find()) {
                Instant start = parseInstant(iso.group());
                if (start != null) {
                    return minuteWindow(start, iso.group());
                }
            }
            Matcher clockTime = CLOCK_TIME.matcher(question);
            if (clockTime.find()) {
                int hour = Integer.parseInt(clockTime.group(1));
                int minute = Integer.parseInt(clockTime.group(2));
                ZoneId zone = clock.getZone();
                LocalDate date = LocalDate.now(clock);
                ZonedDateTime start = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone);
                if (start.toInstant().isAfter(clock.instant())) {
                    start = start.minusDays(1);
                }
                return minuteWindow(start.toInstant(), clockTime.group() + " " + zone);
            }
        }
        Instant end = clock.instant();
        Instant start = end.minusSeconds(300);
        return new TimeWindow(start, end, "last 5 minutes");
    }

    private TimeWindow minuteWindow(Instant start, String label) {
        return new TimeWindow(start, start.plusSeconds(60), label);
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            if (raw.endsWith("Z") || raw.contains("+")) {
                return Instant.parse(raw.endsWith("Z") || raw.length() > 19 ? raw : raw + "Z");
            }
            if (raw.length() == 16) {
                return Instant.parse(raw + ":00Z");
            }
            return Instant.parse(raw);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}
