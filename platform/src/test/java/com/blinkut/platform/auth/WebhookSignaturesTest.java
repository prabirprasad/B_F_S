package com.blinkut.platform.auth;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookSignaturesTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-25T14:30:00Z"), ZoneOffset.UTC);
    private final byte[] body = "{\"status\":\"SUCCEEDED\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void acceptsValidSignature() {
        long timestamp = clock.instant().getEpochSecond();
        String header = WebhookSignatures.header("whsec_aiopen_r2_test", timestamp, body);
        assertThat(WebhookSignatures.verify("whsec_aiopen_r2_test", header, body, 300, clock)).isTrue();
    }

    @Test
    void rejectsTamperedBody() {
        long timestamp = clock.instant().getEpochSecond();
        String header = WebhookSignatures.header("whsec_aiopen_r2_test", timestamp, body);
        byte[] tampered = "{\"status\":\"FAILED\"}".getBytes(StandardCharsets.UTF_8);
        assertThat(WebhookSignatures.verify("whsec_aiopen_r2_test", header, tampered, 300, clock)).isFalse();
    }

    @Test
    void rejectsExpiredTimestamp() {
        long timestamp = clock.instant().getEpochSecond() - 301;
        String header = WebhookSignatures.header("whsec_aiopen_r2_test", timestamp, body);
        assertThat(WebhookSignatures.verify("whsec_aiopen_r2_test", header, body, 300, clock)).isFalse();
    }
}
