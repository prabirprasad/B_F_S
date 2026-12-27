package com.blinkut.platform.events;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "spring.datasource", name = "url")
public class PostgresEventBus {
    private final JdbcTemplate jdbc;

    public PostgresEventBus(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void initialize() {
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS platform");
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS platform.event_queue (
              id BIGSERIAL PRIMARY KEY,
              event_id UUID NOT NULL,
              consumer_group TEXT NOT NULL,
              topic TEXT NOT NULL,
              event_type TEXT NOT NULL,
              partition_key TEXT NOT NULL,
              payload JSONB NOT NULL,
              attempts INTEGER NOT NULL DEFAULT 0,
              available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
              locked_until TIMESTAMPTZ,
              delivered_at TIMESTAMPTZ,
              last_error TEXT,
              created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
              UNIQUE(event_id, consumer_group)
            )
            """);
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_event_queue_ready ON platform.event_queue(consumer_group, available_at, id) WHERE delivered_at IS NULL");
    }

    public void publishInventory(UUID id, String eventType, String key, String payload) {
        enqueue(id, "inventory.events.v1", eventType, key, payload, "catalog-read-model");
        enqueue(id, "inventory.events.v1", eventType, key, payload, "notification-worker");
    }

    public void publishCheckout(UUID id, String eventType, String key, String payload) {
        enqueue(id, "checkout.orders.v1", eventType, key, payload, "notification-worker");
    }

    public void publishDlq(UUID id, String eventType, String key, String payload) {
        enqueue(id, "notify.dlq.v1", eventType, key, payload, "notification-dlq");
    }

    private void enqueue(UUID id, String topic, String type, String key, String payload, String group) {
        jdbc.update("""
            INSERT INTO platform.event_queue(event_id, consumer_group, topic, event_type, partition_key, payload)
            VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))
            ON CONFLICT(event_id, consumer_group) DO NOTHING
            """, id, group, topic, type, key, payload);
    }

    public List<QueuedEvent> claim(String group, int limit) {
        return jdbc.query("""
            WITH ready AS (
              SELECT id FROM platform.event_queue
               WHERE consumer_group = ?
                 AND delivered_at IS NULL
                 AND available_at <= now()
                 AND (locked_until IS NULL OR locked_until < now())
               ORDER BY id
               LIMIT ?
               FOR UPDATE SKIP LOCKED
            )
            UPDATE platform.event_queue q
               SET locked_until = now() + interval '60 seconds',
                   attempts = attempts + 1
              FROM ready
             WHERE q.id = ready.id
            RETURNING q.id, q.event_id, q.topic, q.event_type, q.partition_key, q.payload::text, q.attempts
            """, (rs, row) -> map(rs), group, limit);
    }

    public void acknowledge(long id) {
        jdbc.update("UPDATE platform.event_queue SET delivered_at=now(), locked_until=NULL, last_error=NULL WHERE id=?", id);
    }

    public void retry(long id, int attempts, String error) {
        int delay = Math.min(60, 1 << Math.min(attempts, 6));
        jdbc.update("""
            UPDATE platform.event_queue
               SET locked_until=NULL, available_at=now() + (? * interval '1 second'),
                   last_error=left(?, 2000)
             WHERE id=? AND delivered_at IS NULL
            """, delay, error == null ? "unknown error" : error, id);
    }

    private static QueuedEvent map(ResultSet rs) throws SQLException {
        return new QueuedEvent(rs.getLong("id"), rs.getObject("event_id", UUID.class),
                rs.getString("topic"), rs.getString("event_type"), rs.getString("partition_key"),
                rs.getString("payload"), rs.getInt("attempts"));
    }

    public record QueuedEvent(long id, UUID eventId, String topic, String eventType,
                              String partitionKey, String payload, int attempts) {}
}
