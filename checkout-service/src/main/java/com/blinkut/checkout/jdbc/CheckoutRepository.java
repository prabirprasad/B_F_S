package com.blinkut.checkout.jdbc;

import com.blinkut.checkout.domain.OrderRecord;
import com.blinkut.checkout.domain.OutboxRecord;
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
public class CheckoutRepository {

    private static final long OUTBOX_RELAY_LOCK_KEY = 872314002L;

    private final NamedParameterJdbcTemplate jdbc;

    public CheckoutRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<OrderRecord> findByIdempotencyKey(String key) {
        List<OrderRecord> rows = jdbc.query(
                """
                SELECT o.*
                  FROM checkout.idempotency_keys k
                  JOIN checkout.orders o ON o.id = k.order_id
                 WHERE k.idempotency_key = :key
                """,
                new MapSqlParameterSource("key", key),
                ORDER_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<OrderRecord> findByReservationId(UUID reservationId) {
        List<OrderRecord> rows = jdbc.query(
                "SELECT * FROM checkout.orders WHERE reservation_id = :reservationId",
                new MapSqlParameterSource("reservationId", reservationId),
                ORDER_MAPPER
        );
        return rows.stream().findFirst();
    }

    public String findCorrelationId(UUID id) {
        List<String> rows = jdbc.query(
                "SELECT correlation_id FROM checkout.orders WHERE id = :id",
                new MapSqlParameterSource("id", id),
                (rs, rowNum) -> rs.getString("correlation_id")
        );
        return rows.stream().findFirst().orElse(null);
    }

    public Optional<OrderRecord> findById(UUID id) {
        List<OrderRecord> rows = jdbc.query(
                "SELECT * FROM checkout.orders WHERE id = :id",
                new MapSqlParameterSource("id", id),
                ORDER_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<OrderRecord> lockById(UUID id) {
        List<OrderRecord> rows = jdbc.query(
                "SELECT * FROM checkout.orders WHERE id = :id FOR UPDATE",
                new MapSqlParameterSource("id", id),
                ORDER_MAPPER
        );
        return rows.stream().findFirst();
    }

    public void insertOrder(OrderRecord order, int timeoutSeconds) {
        jdbc.update(
                """
                INSERT INTO checkout.orders (
                    id, user_id, reservation_id, store_id, product_id, qty, amount,
                    status, version, payment_deadline, correlation_id, created_at, updated_at
                ) VALUES (
                    :id, :userId, :reservationId, :storeId, :productId, :qty, :amount,
                    :status, 1, now() + make_interval(secs => :timeoutSeconds), :correlationId, now(), now()
                )
                """,
                orderParams(order)
                        .addValue("timeoutSeconds", timeoutSeconds)
                        .addValue("correlationId", correlationId())
        );
    }

    public void insertIdempotency(String key, String userId, UUID reservationId, UUID orderId) {
        jdbc.update(
                """
                INSERT INTO checkout.idempotency_keys (idempotency_key, user_id, reservation_id, order_id)
                VALUES (:key, :userId, :reservationId, :orderId)
                """,
                new MapSqlParameterSource()
                        .addValue("key", key)
                        .addValue("userId", userId)
                        .addValue("reservationId", reservationId)
                        .addValue("orderId", orderId)
        );
    }

    public void attachPayment(UUID orderId, String paymentId) {
        jdbc.update(
                """
                UPDATE checkout.orders
                   SET payment_id = :paymentId, updated_at = now()
                 WHERE id = :id
                   AND (payment_id IS NULL OR payment_id = :paymentId)
                """,
                new MapSqlParameterSource().addValue("id", orderId).addValue("paymentId", paymentId)
        );
    }

    public Optional<Long> markConfirmed(UUID orderId) {
        List<Long> versions = jdbc.query(
                """
                UPDATE checkout.orders
                   SET status = 'CONFIRMED', version = version + 1, updated_at = now()
                 WHERE id = :id AND status = 'PENDING_PAYMENT'
                RETURNING version
                """,
                new MapSqlParameterSource("id", orderId),
                (rs, rowNum) -> rs.getLong("version")
        );
        return versions.stream().findFirst();
    }

    public Optional<Long> markFailed(UUID orderId, String reason) {
        List<Long> versions = jdbc.query(
                """
                UPDATE checkout.orders
                   SET status = 'FAILED', failure_reason = :reason, version = version + 1, updated_at = now()
                 WHERE id = :id AND status = 'PENDING_PAYMENT'
                RETURNING version
                """,
                new MapSqlParameterSource().addValue("id", orderId).addValue("reason", reason),
                (rs, rowNum) -> rs.getLong("version")
        );
        return versions.stream().findFirst();
    }

    public boolean markWebhookProcessed(String paymentId, String status) {
        return jdbc.update(
                """
                INSERT INTO checkout.processed_webhooks (payment_id, status)
                VALUES (:paymentId, :status)
                ON CONFLICT (payment_id, status) DO NOTHING
                """,
                new MapSqlParameterSource().addValue("paymentId", paymentId).addValue("status", status)
        ) == 1;
    }

    public boolean webhookProcessed(String paymentId, String status) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM checkout.processed_webhooks
                 WHERE payment_id = :paymentId AND status = :status
                """,
                new MapSqlParameterSource().addValue("paymentId", paymentId).addValue("status", status),
                Integer.class
        );
        return count != null && count > 0;
    }

    public List<UUID> findPendingOrderIds(int limit) {
        return jdbc.query(
                """
                SELECT id FROM checkout.orders
                 WHERE status = 'PENDING_PAYMENT'
                   AND payment_id IS NULL
                   AND payment_deadline > now()
                 ORDER BY created_at
                 LIMIT :limit
                """,
                new MapSqlParameterSource("limit", limit),
                (rs, rowNum) -> rs.getObject("id", UUID.class)
        );
    }

    public List<UUID> lockTimedOutOrderIds(int limit) {
        return jdbc.query(
                """
                SELECT id FROM checkout.orders
                 WHERE status = 'PENDING_PAYMENT' AND payment_deadline <= now()
                 ORDER BY payment_deadline
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED
                """,
                new MapSqlParameterSource("limit", limit),
                (rs, rowNum) -> rs.getObject("id", UUID.class)
        );
    }

    public void insertOutbox(UUID eventId, String eventType, String partitionKey, String payloadJson) {
        jdbc.update(
                """
                INSERT INTO checkout.outbox (event_id, event_type, partition_key, payload)
                VALUES (:eventId, :eventType, :partitionKey, CAST(:payload AS jsonb))
                """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("eventType", eventType)
                        .addValue("partitionKey", partitionKey)
                        .addValue("payload", payloadJson)
        );
    }

    public int unpublishedOutboxCount() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM checkout.outbox WHERE published_at IS NULL",
                new MapSqlParameterSource(),
                Integer.class
        );
        return count == null ? 0 : count;
    }

    public boolean tryOutboxRelayLock() {
        Boolean locked = jdbc.queryForObject(
                "SELECT pg_try_advisory_xact_lock(:lockKey)",
                new MapSqlParameterSource("lockKey", OUTBOX_RELAY_LOCK_KEY),
                Boolean.class
        );
        return Boolean.TRUE.equals(locked);
    }

    public List<OutboxRecord> lockUnpublishedOutbox(int limit) {
        return jdbc.query(
                """
                SELECT id, event_id, event_type, partition_key, payload::text AS payload
                  FROM checkout.outbox
                 WHERE published_at IS NULL
                 ORDER BY id
                 LIMIT :limit
                 FOR UPDATE
                """,
                new MapSqlParameterSource("limit", limit),
                OUTBOX_MAPPER
        );
    }

    public List<OutboxRecord> lockAllOutbox(int limit, long afterId) {
        return jdbc.query(
                """
                SELECT id, event_id, event_type, partition_key, payload::text AS payload
                  FROM checkout.outbox
                 WHERE id > :afterId
                 ORDER BY id
                 LIMIT :limit
                 FOR UPDATE
                """,
                new MapSqlParameterSource().addValue("limit", limit).addValue("afterId", afterId),
                OUTBOX_MAPPER
        );
    }

    public void markOutboxPublished(long id) {
        jdbc.update(
                "UPDATE checkout.outbox SET published_at = now() WHERE id = :id AND published_at IS NULL",
                new MapSqlParameterSource("id", id)
        );
    }

    private static String correlationId() {
        String value = org.slf4j.MDC.get(com.blinkut.platform.correlation.CorrelationIds.MDC_KEY);
        return value == null || value.isBlank() ? null : value;
    }

    private static MapSqlParameterSource orderParams(OrderRecord order) {
        return new MapSqlParameterSource()
                .addValue("id", order.id())
                .addValue("userId", order.userId())
                .addValue("reservationId", order.reservationId())
                .addValue("storeId", order.storeId())
                .addValue("productId", order.productId())
                .addValue("qty", order.qty())
                .addValue("amount", order.amount())
                .addValue("status", order.status());
    }

    private static final RowMapper<OrderRecord> ORDER_MAPPER = (rs, rowNum) -> new OrderRecord(
            rs.getObject("id", UUID.class),
            rs.getString("user_id"),
            rs.getObject("reservation_id", UUID.class),
            rs.getString("store_id"),
            rs.getString("product_id"),
            rs.getInt("qty"),
            rs.getInt("amount"),
            rs.getString("status"),
            rs.getString("payment_id"),
            rs.getString("failure_reason"),
            rs.getLong("version"),
            toInstant(rs.getTimestamp("payment_deadline"))
    );

    private static final RowMapper<OutboxRecord> OUTBOX_MAPPER = (rs, rowNum) -> new OutboxRecord(
            rs.getLong("id"),
            rs.getObject("event_id", UUID.class),
            rs.getString("event_type"),
            rs.getString("partition_key"),
            rs.getString("payload")
    );

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
