package com.blinkut.catalog.jdbc;

import com.blinkut.catalog.domain.StoreProduct;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CatalogRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public CatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean markProcessed(UUID eventId) {
        int inserted = jdbc.update(
                """
                INSERT INTO catalog.processed_events (event_id)
                VALUES (:eventId)
                ON CONFLICT (event_id) DO NOTHING
                """,
                new MapSqlParameterSource("eventId", eventId)
        );
        return inserted == 1;
    }

    public void upsertProduct(String productId, String name, int price) {
        jdbc.update(
                """
                INSERT INTO catalog.products (product_id, name, price, updated_at)
                VALUES (:productId, :name, :price, now())
                ON CONFLICT (product_id) DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("productId", productId)
                        .addValue("name", name)
                        .addValue("price", price)
        );
    }

    public Optional<Long> currentVersion(String storeId, String productId) {
        List<Long> rows = jdbc.query(
                """
                SELECT version
                  FROM catalog.store_products
                 WHERE store_id = :storeId AND product_id = :productId
                """,
                new MapSqlParameterSource()
                        .addValue("storeId", storeId)
                        .addValue("productId", productId),
                (rs, rowNum) -> rs.getLong("version")
        );
        return rows.stream().findFirst();
    }

    public void upsertStoreProduct(String storeId, String productId, int available, int reserved, long version) {
        jdbc.update(
                """
                INSERT INTO catalog.store_products (store_id, product_id, available, reserved, version, updated_at)
                VALUES (:storeId, :productId, :available, :reserved, :version, now())
                ON CONFLICT (store_id, product_id) DO UPDATE
                   SET available = EXCLUDED.available,
                       reserved = EXCLUDED.reserved,
                       version = EXCLUDED.version,
                       updated_at = now()
                 WHERE catalog.store_products.version < EXCLUDED.version
                """,
                new MapSqlParameterSource()
                        .addValue("storeId", storeId)
                        .addValue("productId", productId)
                        .addValue("available", available)
                        .addValue("reserved", reserved)
                        .addValue("version", version)
        );
    }

    public List<StoreProduct> findByStore(String storeId) {
        return jdbc.query(
                """
                SELECT sp.store_id, sp.product_id, p.name, p.price, sp.available, sp.reserved, sp.version
                  FROM catalog.store_products sp
                  JOIN catalog.products p ON p.product_id = sp.product_id
                 WHERE sp.store_id = :storeId
                 ORDER BY sp.product_id
                """,
                new MapSqlParameterSource("storeId", storeId),
                STORE_PRODUCT_MAPPER
        );
    }

    public void markConsumerHealthy() {
        jdbc.update(
                """
                UPDATE catalog.projection_state
                   SET last_event_at = now(),
                       consumer_healthy = TRUE
                 WHERE id = 1
                """,
                new MapSqlParameterSource()
        );
    }

    public void markConsumerUnhealthy() {
        jdbc.update(
                """
                UPDATE catalog.projection_state
                   SET last_error_at = now(),
                       consumer_healthy = FALSE
                 WHERE id = 1
                """,
                new MapSqlParameterSource()
        );
    }

    public boolean isProjectionLagging(int lagThresholdSeconds) {
        Boolean lagging = jdbc.queryForObject(
                """
                SELECT (NOT consumer_healthy)
                    OR (last_error_at IS NOT NULL AND last_error_at > COALESCE(last_event_at, TIMESTAMPTZ 'epoch')
                        AND last_error_at > now() - make_interval(secs => :lagThresholdSeconds))
                  FROM catalog.projection_state
                 WHERE id = 1
                """,
                new MapSqlParameterSource("lagThresholdSeconds", lagThresholdSeconds),
                Boolean.class
        );
        return Boolean.TRUE.equals(lagging);
    }

    public Optional<Instant> lastEventAt() {
        List<Instant> rows = jdbc.query(
                "SELECT last_event_at FROM catalog.projection_state WHERE id = 1",
                new MapSqlParameterSource(),
                (rs, rowNum) -> {
                    var ts = rs.getTimestamp("last_event_at");
                    return ts == null ? null : ts.toInstant();
                }
        );
        return rows.stream().findFirst().filter(instant -> instant != null);
    }

    private static final RowMapper<StoreProduct> STORE_PRODUCT_MAPPER = (rs, rowNum) -> new StoreProduct(
            rs.getString("store_id"),
            rs.getString("product_id"),
            rs.getString("name"),
            rs.getInt("price"),
            rs.getInt("available"),
            rs.getInt("reserved"),
            rs.getLong("version")
    );
}
