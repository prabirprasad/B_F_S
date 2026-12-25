package com.blinkut.gateway.limit;

import com.blinkut.gateway.config.GatewayProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

@Component
public class RateLimiter {

    private final StringRedisTemplate redis;
    private final GatewayProperties properties;
    private final Clock clock;

    public RateLimiter(StringRedisTemplate redis, GatewayProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public boolean allowUser(String userId, boolean catalog) {
        int limit = catalog ? properties.catalogUserRateLimitPerSecond() : properties.userRateLimitPerSecond();
        return allow("gw:rl:user:" + userId, limit, catalog);
    }

    public boolean allowIp(String ip) {
        return allowIp(ip, false);
    }

    public boolean allowIp(String ip, boolean failOpen) {
        return allow("gw:rl:ip:" + ip, properties.ipRateLimitPerSecond(), failOpen);
    }

    boolean allow(String prefix, int limit, boolean failOpen) {
        if (limit <= 0) {
            return true;
        }
        long window = clock.instant().getEpochSecond();
        String key = prefix + ":" + window;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofSeconds(2));
            }
            return count == null || count <= limit;
        } catch (RuntimeException ex) {
            return failOpen;
        }
    }
}
