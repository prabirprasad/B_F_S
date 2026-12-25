package com.blinkut.payment.jdbc;

import com.blinkut.payment.domain.PaymentRecord;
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
public class PaymentRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public PaymentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<PaymentRecord> findById(UUID id) {
        return queryOne("SELECT * FROM payment.payments WHERE id = :id", new MapSqlParameterSource("id", id));
    }

    public Optional<PaymentRecord> findByOrderId(UUID orderId) {
        return queryOne(
                "SELECT * FROM payment.payments WHERE order_id = :orderId",
                new MapSqlParameterSource("orderId", orderId)
        );
    }

    public Optional<PaymentRecord> lockById(UUID id) {
        return queryOne(
                "SELECT * FROM payment.payments WHERE id = :id FOR UPDATE",
                new MapSqlParameterSource("id", id)
        );
    }

    public void insert(PaymentRecord payment, long delayMs) {
        jdbc.update(
                """
                INSERT INTO payment.payments (
                    id, order_id, amount, status, webhook_attempts, next_webhook_at,
                    correlation_id, created_at, updated_at
                ) VALUES (
                    :id, :orderId, :amount, :status, 0,
                    now() + make_interval(secs => :delaySeconds),
                    :correlationId, now(), now()
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", payment.id())
                        .addValue("orderId", payment.orderId())
                        .addValue("amount", payment.amount())
                        .addValue("status", payment.status())
                        .addValue("delaySeconds", delayMs / 1000.0)
                        .addValue("correlationId", payment.correlationId())
        );
    }

    public List<PaymentRecord> lockDueWebhooks(int limit) {
        return jdbc.query(
                """
                SELECT * FROM payment.payments
                 WHERE next_webhook_at IS NOT NULL AND next_webhook_at <= now()
                 ORDER BY next_webhook_at
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED
                """,
                new MapSqlParameterSource("limit", limit),
                MAPPER
        );
    }

    public void markOutcome(UUID id, String status) {
        jdbc.update(
                """
                UPDATE payment.payments
                   SET status = :status, updated_at = now()
                 WHERE id = :id AND status = 'CREATED'
                """,
                new MapSqlParameterSource().addValue("id", id).addValue("status", status)
        );
    }

    public void deferWebhook(UUID id, long delayMs) {
        jdbc.update(
                """
                UPDATE payment.payments
                   SET next_webhook_at = now() + make_interval(secs => :delaySeconds),
                       updated_at = now()
                 WHERE id = :id
                """,
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("delaySeconds", delayMs / 1000.0)
        );
    }

    public void scheduleRetry(UUID id, long delayMs) {
        jdbc.update(
                """
                UPDATE payment.payments
                   SET webhook_attempts = webhook_attempts + 1,
                       next_webhook_at = now() + make_interval(secs => :delaySeconds),
                       updated_at = now()
                 WHERE id = :id
                """,
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("delaySeconds", delayMs / 1000.0)
        );
    }

    public void markWebhookDelivered(UUID id) {
        jdbc.update(
                """
                UPDATE payment.payments
                   SET webhook_attempts = webhook_attempts + 1,
                       next_webhook_at = NULL,
                       updated_at = now()
                 WHERE id = :id
                """,
                new MapSqlParameterSource("id", id)
        );
    }

    public boolean markRefunded(UUID id) {
        return jdbc.update(
                """
                UPDATE payment.payments
                   SET status = 'REFUNDED', next_webhook_at = NULL, updated_at = now()
                 WHERE id = :id AND status IN ('CREATED', 'SUCCEEDED', 'FAILED')
                """,
                new MapSqlParameterSource("id", id)
        ) == 1;
    }

    private Optional<PaymentRecord> queryOne(String sql, MapSqlParameterSource params) {
        List<PaymentRecord> rows = jdbc.query(sql, params, MAPPER);
        return rows.stream().findFirst();
    }

    private static final RowMapper<PaymentRecord> MAPPER = (rs, rowNum) -> new PaymentRecord(
            rs.getObject("id", UUID.class),
            rs.getObject("order_id", UUID.class),
            rs.getInt("amount"),
            rs.getString("status"),
            rs.getInt("webhook_attempts"),
            toInstant(rs.getTimestamp("next_webhook_at")),
            rs.getString("correlation_id")
    );

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
