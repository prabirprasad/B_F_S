CREATE SCHEMA IF NOT EXISTS inventory;

CREATE TABLE inventory.stock_items (
    store_id    TEXT        NOT NULL,
    product_id  TEXT        NOT NULL,
    on_hand     INTEGER     NOT NULL,
    reserved    INTEGER     NOT NULL,
    available   INTEGER     NOT NULL,
    version     BIGINT      NOT NULL DEFAULT 0,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (store_id, product_id),
    CONSTRAINT stock_on_hand_non_negative CHECK (on_hand >= 0),
    CONSTRAINT stock_reserved_non_negative CHECK (reserved >= 0),
    CONSTRAINT stock_available_non_negative CHECK (available >= 0),
    CONSTRAINT stock_counters_balance CHECK (available + reserved = on_hand)
);

CREATE TABLE inventory.reservations (
    id              UUID        PRIMARY KEY,
    store_id        TEXT        NOT NULL,
    product_id      TEXT        NOT NULL,
    user_id         TEXT        NOT NULL,
    qty             INTEGER     NOT NULL,
    status          TEXT        NOT NULL,
    order_id        TEXT,
    release_reason  TEXT,
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT reservations_qty_positive CHECK (qty > 0),
    CONSTRAINT reservations_status_known CHECK (status IN ('ACTIVE', 'HELD', 'CONFIRMED', 'RELEASED')),
    CONSTRAINT reservations_release_reason_required CHECK (
        (status <> 'RELEASED' AND release_reason IS NULL)
        OR (status = 'RELEASED' AND release_reason IS NOT NULL)
    ),
    CONSTRAINT reservations_order_required CHECK (
        status NOT IN ('HELD', 'CONFIRMED') OR order_id IS NOT NULL
    ),
    CONSTRAINT reservations_stock_fk FOREIGN KEY (store_id, product_id)
        REFERENCES inventory.stock_items (store_id, product_id)
);

CREATE UNIQUE INDEX reservations_one_order
    ON inventory.reservations (order_id)
    WHERE order_id IS NOT NULL;

CREATE INDEX reservations_expiry_sweep
    ON inventory.reservations (expires_at)
    WHERE status IN ('ACTIVE', 'HELD');

CREATE INDEX reservations_open_by_product
    ON inventory.reservations (store_id, product_id)
    WHERE status IN ('ACTIVE', 'HELD');

CREATE TABLE inventory.outbox (
    id              BIGSERIAL   PRIMARY KEY,
    event_id        UUID        NOT NULL UNIQUE,
    event_type      TEXT        NOT NULL,
    partition_key   TEXT        NOT NULL,
    payload         JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);

CREATE INDEX outbox_unpublished
    ON inventory.outbox (id)
    WHERE published_at IS NULL;

CREATE TABLE inventory.processed_events (
    event_id      UUID        PRIMARY KEY,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
