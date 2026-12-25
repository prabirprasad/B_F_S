package com.blinkut.platform.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

public class AccessTokenService {

    private static final String HMAC_SHA256 = "HmacSHA256";

    private final byte[] secret;
    private final long ttlSeconds;
    private final Clock clock;

    public AccessTokenService(String secret, long ttlSeconds, Clock clock) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("TOKEN_SECRET must be set");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
        this.clock = clock;
    }

    public String issue(String userId) {
        Objects.requireNonNull(userId, "userId");
        long expiresAt = Instant.now(clock).getEpochSecond() + ttlSeconds;
        String payload = userId + "." + expiresAt;
        return payload + "." + sign(payload);
    }

    public String requireUserId(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("Missing token");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new InvalidTokenException("Malformed token");
        }
        String userId = parts[0];
        String expiresAtRaw = parts[1];
        String signature = parts[2];
        if (userId.isBlank()) {
            throw new InvalidTokenException("Malformed token");
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(expiresAtRaw);
        } catch (NumberFormatException ex) {
            throw new InvalidTokenException("Malformed token");
        }
        String payload = userId + "." + expiresAtRaw;
        if (!MessageDigest.isEqual(sign(payload).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            throw new InvalidTokenException("Invalid token signature");
        }
        if (Instant.now(clock).getEpochSecond() >= expiresAt) {
            throw new InvalidTokenException("Token expired");
        }
        return userId;
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret, HMAC_SHA256));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to sign token", ex);
        }
    }
}
