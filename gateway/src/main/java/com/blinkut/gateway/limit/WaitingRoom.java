package com.blinkut.gateway.limit;

import com.blinkut.gateway.config.GatewayProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

@Component
public class WaitingRoom {

    private final StringRedisTemplate redis;
    private final GatewayProperties properties;
    private final Clock clock;

    public WaitingRoom(StringRedisTemplate redis, GatewayProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public Admission admit(String storeId, String productId, String userId) {
        if (!properties.waitingRoomEnabled() || !properties.isFlashProduct(productId)) {
            return Admission.allowed();
        }
        String queueKey = "gw:wr:" + storeId + ":" + productId;
        String admitKey = "gw:wr:admit:" + storeId + ":" + productId + ":" + clock.instant().getEpochSecond();
        try {
            redis.opsForZSet().addIfAbsent(queueKey, userId, clock.millis());
            redis.expire(queueKey, Duration.ofMinutes(10));
            Long rank = redis.opsForZSet().rank(queueKey, userId);
            long position = rank == null ? 0 : rank;
            int slots = Math.max(properties.waitingRoomAdmitPerSecond(), 1);
            if (position >= slots) {
                return Admission.queued(position + 1, retryAfterSeconds(position, slots));
            }
            Long admitted = redis.opsForValue().increment(admitKey);
            if (admitted != null && admitted == 1L) {
                redis.expire(admitKey, Duration.ofSeconds(2));
            }
            if (admitted != null && admitted <= slots) {
                redis.opsForZSet().remove(queueKey, userId);
                return Admission.allowed();
            }
            return Admission.queued(position + 1, 1);
        } catch (RuntimeException ex) {
            // Redis is an optimization for admission ordering, not the source of inventory truth.
            // Let PostgreSQL's conditional stock update make the final reservation decision.
            return Admission.allowed();
        }
    }

    static int retryAfterSeconds(long position, int slots) {
        long ahead = Math.max(position - slots + 1, 1);
        return (int) Math.max(1, (ahead + slots - 1) / slots);
    }

    public record Admission(boolean admitted, long position, int retryAfterSeconds) {
        static Admission allowed() {
            return new Admission(true, 0, 0);
        }

        static Admission queued(long position, int retryAfterSeconds) {
            return new Admission(false, position, retryAfterSeconds);
        }
    }
}
