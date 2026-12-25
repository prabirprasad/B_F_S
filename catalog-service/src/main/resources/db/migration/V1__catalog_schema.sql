CREATE SCHEMA IF NOT EXISTS catalog;

CREATE TABLE catalog.products (
    product_id  TEXT        PRIMARY KEY,
    name        TEXT        NOT NULL,
    price       INTEGER     NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT catalog_price_non_negative CHECK (price >= 0)
);

CREATE TABLE catalog.store_products (
    store_id     TEXT        NOT NULL,
    product_id   TEXT        NOT NULL,
    available    INTEGER     NOT NULL,
    reserved     INTEGER     NOT NULL DEFAULT 0,
    version      BIGINT      NOT NULL DEFAULT 0,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (store_id, product_id),
    CONSTRAINT catalog_available_non_negative CHECK (available >= 0),
    CONSTRAINT catalog_reserved_non_negative CHECK (reserved >= 0),
    CONSTRAINT catalog_store_product_fk FOREIGN KEY (product_id)
        REFERENCES catalog.products (product_id)
);

CREATE TABLE catalog.processed_events (
    event_id      UUID        PRIMARY KEY,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE catalog.projection_state (
    id                 SMALLINT    PRIMARY KEY DEFAULT 1,
    last_event_at      TIMESTAMPTZ,
    last_error_at      TIMESTAMPTZ,
    consumer_healthy   BOOLEAN     NOT NULL DEFAULT TRUE,
    CONSTRAINT catalog_projection_singleton CHECK (id = 1)
);

INSERT INTO catalog.projection_state (id, consumer_healthy) VALUES (1, TRUE);
