package com.blinkut.notify.jdbc;

import com.blinkut.notify.domain.NotificationRecord;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NotifyRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public NotifyRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean alreadyProcessed(UUID eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notify.processed_events WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                Integer.class
        );
        return count != null && count > 0;
    }

    public void markProcessed(UUID eventId) {
        jdbc.update(
                """
                INSERT INTO notify.processed_events (event_id)
                VALUES (:eventId)
                ON CONFLICT (event_id) DO NOTHING
                """,
                new MapSqlParameterSource("eventId", eventId)
        );
    }

    public Optional<NotificationRecord> findByEventId(UUID eventId) {
        return queryOne(
                "SELECT * FROM notify.notifications WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId)
        );
    }

    public Optional<NotificationRecord> findById(UUID id) {
        return queryOne(
                "SELECT * FROM notify.notifications WHERE id = :id",
                new MapSqlParameterSource("id", id)
        );
    }

    public Optional<String> findUserIdByOrderId(String orderId) {
        List<String> rows = jdbc.query(
                """
                SELECT user_id FROM notify.notifications
                 WHERE order_id = :orderId AND user_id IS NOT NULL
                 ORDER BY created_at
                 LIMIT 1
                """,
                new MapSqlParameterSource("orderId", orderId),
                (rs, rowNum) -> rs.getString("user_id")
        );
        return rows.stream().findFirst();
    }

    public Optional<String> findUserIdByReservationId(String reservationId) {
        List<String> rows = jdbc.query(
                """
                SELECT user_id FROM notify.notifications
                 WHERE reservation_id = :reservationId AND user_id IS NOT NULL
                 ORDER BY created_at
                 LIMIT 1
                """,
                new MapSqlParameterSource("reservationId", reservationId),
                (rs, rowNum) -> rs.getString("user_id")
        );
        return rows.stream().findFirst();
    }

    public void insertPending(NotificationRecord notification) {
        jdbc.update(
                """
                INSERT INTO notify.notifications (
                    id, event_id, user_id, order_id, reservation_id, channel, template,
                    status, attempts, source_topic, payload, created_at
                ) VALUES (
                    :id, :eventId, :userId, :orderId, :reservationId, :channel, :template,
                    'PENDING', 0, :sourceTopic, CAST(:payload AS jsonb), now()
                )
                ON CONFLICT (event_id) DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("id", notification.id())
                        .addValue("eventId", notification.eventId())
                        .addValue("userId", notification.userId())
                        .addValue("orderId", notification.orderId())
                        .addValue("reservationId", notification.reservationId())
                        .addValue("channel", notification.channel())
                        .addValue("template", notification.template())
                        .addValue("sourceTopic", notification.sourceTopic())
                        .addValue("payload", notification.payload())
        );
    }

    public Optional<NotificationRecord> claimForSend(UUID id) {
        List<NotificationRecord> rows = jdbc.query(
                """
                UPDATE notify.notifications
                   SET status = 'SENDING',
                       claimed_at = now()
                 WHERE id = :id
                   AND (
                        status IN ('PENDING', 'FAILED')
                        OR (status = 'SENDING' AND claimed_at < now() - interval '30 seconds')
                   )
                RETURNING *
                """,
                new MapSqlParameterSource("id", id),
                MAPPER
        );
        return rows.stream().findFirst();
    }

    public void markSent(UUID id) {
        jdbc.update(
                """
                UPDATE notify.notifications
                   SET status = 'SENT', sent_at = now(), last_error = NULL, claimed_at = NULL
                 WHERE id = :id
                   AND status = 'SENDING'
                """,
                new MapSqlParameterSource("id", id)
        );
    }

    public int markFailed(UUID id, String error) {
        jdbc.update(
                """
                UPDATE notify.notifications
                   SET status = 'FAILED', attempts = attempts + 1, last_error = :error, claimed_at = NULL
                 WHERE id = :id
                """,
                new MapSqlParameterSource().addValue("id", id).addValue("error", error)
        );
        return findById(id).map(NotificationRecord::attempts).orElse(0);
    }

    public void markDead(UUID id, String error) {
        jdbc.update(
                """
                UPDATE notify.notifications
                   SET status = 'DEAD', last_error = :error
                 WHERE id = :id
                """,
                new MapSqlParameterSource().addValue("id", id).addValue("error", error)
        );
    }

    public void resetForReplay(UUID id) {
        jdbc.update(
                """
                UPDATE notify.notifications
                   SET status = 'PENDING', attempts = 0, last_error = NULL, sent_at = NULL, claimed_at = NULL
                 WHERE id = :id
                """,
                new MapSqlParameterSource("id", id)
        );
        findById(id).ifPresent(record -> jdbc.update(
                "DELETE FROM notify.processed_events WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", record.eventId())
        ));
    }

    public List<NotificationRecord> findRetryable(int limit) {
        return jdbc.query(
                """
                SELECT * FROM notify.notifications
                 WHERE status IN ('PENDING', 'FAILED')
                    OR (status = 'SENDING' AND claimed_at < now() - interval '30 seconds')
                 ORDER BY created_at
                 LIMIT :limit
                """,
                new MapSqlParameterSource("limit", limit),
                MAPPER
        );
    }

    public List<NotificationRecord> findByStatus(String status, int limit) {
        return jdbc.query(
                """
                SELECT * FROM notify.notifications
                 WHERE status = :status
                 ORDER BY created_at
                 LIMIT :limit
                """,
                new MapSqlParameterSource().addValue("status", status).addValue("limit", limit),
                MAPPER
        );
    }

    public int countByStatus(String status) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notify.notifications WHERE status = :status",
                new MapSqlParameterSource("status", status),
                Integer.class
        );
        return count == null ? 0 : count;
    }

    public int countSentByEventId(UUID eventId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM notify.notifications
                 WHERE event_id = :eventId AND status = 'SENT'
                """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class
        );
        return count == null ? 0 : count;
    }

    private Optional<NotificationRecord> queryOne(String sql, MapSqlParameterSource params) {
        List<NotificationRecord> rows = jdbc.query(sql, params, MAPPER);
        return rows.stream().findFirst();
    }

    private static final RowMapper<NotificationRecord> MAPPER = (rs, rowNum) -> new NotificationRecord(
            rs.getObject("id", UUID.class),
            rs.getObject("event_id", UUID.class),
            rs.getString("user_id"),
            rs.getString("order_id"),
            rs.getString("reservation_id"),
            rs.getString("channel"),
            rs.getString("template"),
            rs.getString("status"),
            rs.getInt("attempts"),
            rs.getString("last_error"),
            rs.getString("source_topic"),
            rs.getString("payload"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("sent_at"))
    );

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
