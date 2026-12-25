package com.blinkut.aiops.explain;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class TimeWindowParserTest {

    private final TimeWindowParser parser = new TimeWindowParser(
            Clock.fixed(Instant.parse("2026-12-25T15:10:00Z"), ZoneOffset.UTC)
    );

    @Test
    void parsesClockTimeFromQuestion() {
        TimeWindow window = parser.parse("why did checkout errors spike at 20:03?", null, null);
        assertThat(window.from()).isEqualTo(Instant.parse("2026-12-24T20:03:00Z"));
        assertThat(window.to()).isEqualTo(Instant.parse("2026-12-24T20:04:00Z"));
    }

    @Test
    void usesExplicitRangeWhenProvided() {
        TimeWindow window = parser.parse(
                "ignored",
                "2026-12-25T14:33:00Z",
                "2026-12-25T14:34:00Z"
        );
        assertThat(window.from()).isEqualTo(Instant.parse("2026-12-25T14:33:00Z"));
        assertThat(window.to()).isEqualTo(Instant.parse("2026-12-25T14:34:00Z"));
    }
}
