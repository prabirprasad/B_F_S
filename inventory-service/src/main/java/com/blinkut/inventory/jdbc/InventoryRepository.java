package com.blinkut.inventory.jdbc;

import com.blinkut.inventory.domain.OutboxRecord;
import com.blinkut.inventory.domain.Reservation;
import com.blinkut.inventory.domain.ReservationStatus;
import com.blinkut.inventory.domain.StockItem;
import com.blinkut.inventory.domain.StoreStock;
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
public class InventoryRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public InventoryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StockItem> findStock(String storeId, String productId) {
        List<StockItem> rows = jdbc.query(
                """
                SELECT store_id, product_id, on_hand, reserved, available, version
                  FROM inventory.stock_items
                 WHERE store_id = :storeId AND product_id = :productId
                """,
                stockParams(storeId, productId),
                STOCK_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<StockItem> lockStock(String storeId, String productId) {
        List<StockItem> rows = jdbc.query(
                """
                SELECT store_id, product_id, on_hand, reserved, available, version
                  FROM inventory.stock_items
                 WHERE store_id = :storeId AND product_id = :productId
                 FOR UPDATE
                """,
                stockParams(storeId, productId),
                STOCK_MAPPER
        );
        return rows.stream().findFirst();
    }

    public void upsertStore(String storeId, String name, double lat, double lng) {
        jdbc.update(
                """
                INSERT INTO inventory.stores (store_id, name, lat, lng)
                VALUES (:storeId, :name, :lat, :lng)
                ON CONFLICT (store_id) DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("storeId", storeId)
                        .addValue("name", name)
                        .addValue("lat", lat)
                        .addValue("lng", lng)
        );
    }

    public List<StoreStock> storesSelling(String productId) {
        return jdbc.query(
                """
                SELECT s.store_id, s.name, s.lat, s.lng, i.available
                  FROM inventory.stock_items i
                  JOIN inventory.stores s ON s.store_id = i.store_id
                 WHERE i.product_id = :productId
                """,
                new MapSqlParameterSource("productId", productId),
                (rs, rowNum) -> new StoreStock(
                        rs.getString("store_id"),
                        rs.getString("name"),
                        rs.getDouble("lat"),
                        rs.getDouble("lng"),
                        rs.getInt("available")
                )
        );
    }

    public List<RestockRow> restockRows(int windowMinutes) {
        return jdbc.query(
                """
                SELECT s.store_id,
                       s.product_id,
                       s.available,
                       s.on_hand,
                       COALESCE(SUM(r.qty) FILTER (
                           WHERE r.status = 'CONFIRMED'
                             AND r.updated_at >= now() - make_interval(mins => :windowMinutes)
                             AND r.updated_at >= s.seeded_at
                       ), 0) AS sold
                  FROM inventory.stock_items s
                  LEFT JOIN inventory.reservations r
                    ON r.store_id = s.store_id AND r.product_id = s.product_id
                 GROUP BY s.store_id, s.product_id, s.available, s.on_hand
                 ORDER BY sold DESC, s.available ASC
                """,
                new MapSqlParameterSource("windowMinutes", windowMinutes),
                (rs, rowNum) -> new RestockRow(
                        rs.getString("store_id"),
                        rs.getString("product_id"),
                        rs.getInt("available"),
                        rs.getInt("on_hand"),
                        rs.getInt("sold")
                )
        );
    }

    public record RestockRow(String storeId, String productId, int available, int onHand, int sold) {
    }

    public void insertStockIfAbsent(String storeId, String productId, int stock) {
        jdbc.update(
                """
                INSERT INTO inventory.stock_items (store_id, product_id, on_hand, reserved, available, version, updated_at, seeded_at)
                VALUES (:storeId, :productId, :stock, 0, :stock, 1, now(), now())
                ON CONFLICT (store_id, product_id) DO NOTHING
                """,
                stockParams(storeId, productId).addValue("stock", stock)
        );
    }

    public StockItem resetStock(String storeId, String productId, int stock) {
        return jdbc.queryForObject(
                """
                UPDATE inventory.stock_items
                   SET on_hand = :stock,
                       reserved = 0,
                       available = :stock,
                       version = version + 1,
                       updated_at = now(),
                       seeded_at = now()
                 WHERE store_id = :storeId AND product_id = :productId
                RETURNING store_id, product_id, on_hand, reserved, available, version
                """,
                stockParams(storeId, productId).addValue("stock", stock),
                STOCK_MAPPER
        );
    }

    public Optional<StockItem> tryReserve(String storeId, String productId, int qty) {
        List<StockItem> rows = jdbc.query(
                """
                UPDATE inventory.stock_items
                   SET available = available - :qty,
                       reserved = reserved + :qty,
                       version = version + 1,
                       updated_at = now()
                 WHERE store_id = :storeId
                   AND product_id = :productId
                   AND available >= :qty
                RETURNING store_id, product_id, on_hand, reserved, available, version
                """,
                stockParams(storeId, productId).addValue("qty", qty),
                STOCK_MAPPER
        );
        return rows.stream().findFirst();
    }

    public StockItem confirmStock(String storeId, String productId, int qty) {
        return jdbc.queryForObject(
                """
                UPDATE inventory.stock_items
                   SET reserved = reserved - :qty,
                       on_hand = on_hand - :qty,
                       version = version + 1,
                       updated_at = now()
                 WHERE store_id = :storeId
                   AND product_id = :productId
                   AND reserved >= :qty
                   AND on_hand >= :qty
                RETURNING store_id, product_id, on_hand, reserved, available, version
                """,
                stockParams(storeId, productId).addValue("qty", qty),
                STOCK_MAPPER
        );
    }

    public StockItem releaseStock(String storeId, String productId, int qty) {
        return jdbc.queryForObject(
                """
                UPDATE inventory.stock_items
                   SET reserved = reserved - :qty,
                       available = available + :qty,
                       version = version + 1,
                       updated_at = now()
                 WHERE store_id = :storeId
                   AND product_id = :productId
                   AND reserved >= :qty
                RETURNING store_id, product_id, on_hand, reserved, available, version
                """,
                stockParams(storeId, productId).addValue("qty", qty),
                STOCK_MAPPER
        );
    }

    public Reservation insertReservation(
            UUID id,
            String storeId,
            String productId,
            String userId,
            int qty,
            int ttlSeconds
    ) {
        return jdbc.queryForObject(
                """
                INSERT INTO inventory.reservations (
                    id, store_id, product_id, user_id, qty, status, expires_at, correlation_id, created_at, updated_at
                ) VALUES (
                    :id, :storeId, :productId, :userId, :qty, 'ACTIVE',
                    now() + make_interval(secs => :ttlSeconds), :correlationId, now(), now()
                )
                RETURNING id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                """,
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("storeId", storeId)
                        .addValue("productId", productId)
                        .addValue("userId", userId)
                        .addValue("qty", qty)
                        .addValue("ttlSeconds", ttlSeconds)
                        .addValue("correlationId", correlationId()),
                RESERVATION_MAPPER
        );
    }

    public Optional<Reservation> findReservation(UUID id) {
        List<Reservation> rows = jdbc.query(
                """
                SELECT id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                  FROM inventory.reservations
                 WHERE id = :id
                """,
                new MapSqlParameterSource("id", id),
                RESERVATION_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<Reservation> lockReservation(UUID id) {
        List<Reservation> rows = jdbc.query(
                """
                SELECT id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                  FROM inventory.reservations
                 WHERE id = :id
                 FOR UPDATE
                """,
                new MapSqlParameterSource("id", id),
                RESERVATION_MAPPER
        );
        return rows.stream().findFirst();
    }

    public List<Reservation> lockOpenReservations(String storeId, String productId) {
        return jdbc.query(
                """
                SELECT id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                  FROM inventory.reservations
                 WHERE store_id = :storeId
                   AND product_id = :productId
                   AND status IN ('ACTIVE', 'HELD')
                 FOR UPDATE
                """,
                stockParams(storeId, productId),
                RESERVATION_MAPPER
        );
    }

    public List<UUID> findExpiredReservationIds(int limit) {
        return jdbc.query(
                """
                SELECT id
                  FROM inventory.reservations
                 WHERE status IN ('ACTIVE', 'HELD')
                   AND expires_at <= now()
                 ORDER BY expires_at
                 LIMIT :limit
                """,
                new MapSqlParameterSource("limit", limit),
                (rs, rowNum) -> rs.getObject("id", UUID.class)
        );
    }

    public Optional<Reservation> markHeld(UUID id, String orderId, int holdSeconds) {
        List<Reservation> rows = jdbc.query(
                """
                UPDATE inventory.reservations
                   SET status = 'HELD',
                       order_id = :orderId,
                       expires_at = now() + make_interval(secs => :holdSeconds),
                       updated_at = now()
                 WHERE id = :id
                   AND status = 'ACTIVE'
                   AND expires_at > now()
                RETURNING id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                """,
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("orderId", orderId)
                        .addValue("holdSeconds", holdSeconds),
                RESERVATION_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<Reservation> markConfirmed(UUID id) {
        List<Reservation> rows = jdbc.query(
                """
                UPDATE inventory.reservations
                   SET status = 'CONFIRMED',
                       updated_at = now()
                 WHERE id = :id
                   AND status = 'HELD'
                   AND expires_at > now()
                RETURNING id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                """,
                new MapSqlParameterSource("id", id),
                RESERVATION_MAPPER
        );
        return rows.stream().findFirst();
    }

    public Optional<Reservation> markReleased(UUID id, String reason) {
        List<Reservation> rows = jdbc.query(
                """
                UPDATE inventory.reservations
                   SET status = 'RELEASED',
                       release_reason = :reason,
                       updated_at = now()
                 WHERE id = :id
                   AND status IN ('ACTIVE', 'HELD')
                RETURNING id, store_id, product_id, user_id, qty, status, order_id, release_reason, expires_at
                """,
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("reason", reason),
                RESERVATION_MAPPER
        );
        return rows.stream().findFirst();
    }

    public String findReservationCorrelation(UUID id) {
        List<String> rows = jdbc.query(
                "SELECT correlation_id FROM inventory.reservations WHERE id = :id",
                new MapSqlParameterSource("id", id),
                (rs, rowNum) -> rs.getString("correlation_id")
        );
        return rows.stream().findFirst().orElse(null);
    }

    public boolean isExpired(UUID id) {
        Boolean expired = jdbc.queryForObject(
                """
                SELECT expires_at <= now()
                  FROM inventory.reservations
                 WHERE id = :id
                """,
                new MapSqlParameterSource("id", id),
                Boolean.class
        );
        return Boolean.TRUE.equals(expired);
    }

    public void insertOutbox(UUID eventId, String eventType, String partitionKey, String payloadJson) {
        jdbc.update(
                """
                INSERT INTO inventory.outbox (event_id, event_type, partition_key, payload)
                VALUES (:eventId, :eventType, :partitionKey, CAST(:payload AS jsonb))
                """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("eventType", eventType)
                        .addValue("partitionKey", partitionKey)
                        .addValue("payload", payloadJson)
        );
    }

    public int oversellCount() {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM inventory.stock_items s
                 WHERE s.available < 0
                    OR s.reserved < 0
                    OR s.on_hand < 0
                    OR s.available + s.reserved <> s.on_hand
                    OR s.reserved <> COALESCE((
                        SELECT SUM(r.qty)
                          FROM inventory.reservations r
                         WHERE r.store_id = s.store_id
                           AND r.product_id = s.product_id
                           AND r.status IN ('ACTIVE', 'HELD')
                    ), 0)
                """,
                new MapSqlParameterSource(),
                Integer.class
        );
        return count == null ? 0 : count;
    }

    public int unpublishedOutboxCount() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory.outbox WHERE published_at IS NULL",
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
                  FROM inventory.outbox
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
                  FROM inventory.outbox
                 WHERE id > :afterId
                 ORDER BY id
                 LIMIT :limit
                 FOR UPDATE
                """,
                new MapSqlParameterSource()
                        .addValue("limit", limit)
                        .addValue("afterId", afterId),
                OUTBOX_MAPPER
        );
    }

    public void markOutboxPublished(long id) {
        jdbc.update(
                """
                UPDATE inventory.outbox
                   SET published_at = now()
                 WHERE id = :id
                   AND published_at IS NULL
                """,
                new MapSqlParameterSource("id", id)
        );
    }

    private static String correlationId() {
        String value = org.slf4j.MDC.get(com.blinkut.platform.correlation.CorrelationIds.MDC_KEY);
        return value == null || value.isBlank() ? null : value;
    }

    private static MapSqlParameterSource stockParams(String storeId, String productId) {
        return new MapSqlParameterSource()
                .addValue("storeId", storeId)
                .addValue("productId", productId);
    }

    private static final RowMapper<StockItem> STOCK_MAPPER = (rs, rowNum) -> new StockItem(
            rs.getString("store_id"),
            rs.getString("product_id"),
            rs.getInt("on_hand"),
            rs.getInt("reserved"),
            rs.getInt("available"),
            rs.getLong("version")
    );

    private static final RowMapper<Reservation> RESERVATION_MAPPER = (rs, rowNum) -> new Reservation(
            rs.getObject("id", UUID.class),
            rs.getString("store_id"),
            rs.getString("product_id"),
            rs.getString("user_id"),
            rs.getInt("qty"),
            ReservationStatus.valueOf(rs.getString("status")),
            rs.getString("order_id"),
            rs.getString("release_reason"),
            toInstant(rs.getTimestamp("expires_at"))
    );

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static final long OUTBOX_RELAY_LOCK_KEY = 872314001L;

    private static final RowMapper<OutboxRecord> OUTBOX_MAPPER = (rs, rowNum) -> new OutboxRecord(
            rs.getLong("id"),
            rs.getObject("event_id", UUID.class),
            rs.getString("event_type"),
            rs.getString("partition_key"),
            rs.getString("payload")
    );
}
