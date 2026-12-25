package com.blinkut.platform.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-25T14:30:00Z"), ZoneOffset.UTC);
    private final AccessTokenService tokens = new AccessTokenService("test-secret-value-32-bytes-min", 3600, clock);

    @Test
    void issuesAndReadsUserId() {
        String token = tokens.issue("user-1");
        assertThat(tokens.requireUserId(token)).isEqualTo("user-1");
    }

    @Test
    void rejectsTamperedToken() {
        String token = tokens.issue("user-1") + "00";
        assertThatThrownBy(() -> tokens.requireUserId(token))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsExpiredToken() {
        AccessTokenService shortLived = new AccessTokenService("test-secret-value-32-bytes-min", 1, clock);
        String token = shortLived.issue("user-1");
        AccessTokenService later = new AccessTokenService(
                "test-secret-value-32-bytes-min",
                1,
                Clock.fixed(Instant.parse("2026-12-25T14:30:02Z"), ZoneOffset.UTC)
        );
        assertThatThrownBy(() -> later.requireUserId(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expired");
    }
}
