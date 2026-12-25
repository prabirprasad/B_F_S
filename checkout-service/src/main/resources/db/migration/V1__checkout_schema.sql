CREATE SCHEMA IF NOT EXISTS checkout;

CREATE TABLE checkout.orders (
    id               UUID        PRIMARY KEY,
    user_id          TEXT        NOT NULL,
    reservation_id   UUID        NOT NULL UNIQUE,
    store_id         TEXT        NOT NULL,
    product_id       TEXT        NOT NULL,
    qty              INTEGER     NOT NULL,
    amount           INTEGER     NOT NULL,
    status           TEXT        NOT NULL,
    payment_id       TEXT,
    failure_reason   TEXT,
    version          INTEGER     NOT NULL DEFAULT 1,
    payment_deadline TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT checkout_qty_positive CHECK (qty > 0),
    CONSTRAINT checkout_amount_positive CHECK (amount > 0),
    CONSTRAINT checkout_status_known CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'FAILED'))
);

CREATE TABLE checkout.idempotency_keys (
    idempotency_key TEXT        PRIMARY KEY,
    user_id         TEXT        NOT NULL,
    reservation_id  UUID        NOT NULL,
    order_id        UUID        NOT NULL UNIQUE REFERENCES checkout.orders (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE checkout.processed_webhooks (
    payment_id    TEXT        NOT NULL,
    status        TEXT        NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (payment_id, status)
);

CREATE TABLE checkout.outbox (
    id              BIGSERIAL   PRIMARY KEY,
    event_id        UUID        NOT NULL UNIQUE,
    event_type      TEXT        NOT NULL,
    partition_key   TEXT        NOT NULL,
    payload         JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);

CREATE INDEX checkout_outbox_unpublished
    ON checkout.outbox (id)
    WHERE published_at IS NULL;

CREATE INDEX checkout_orders_pending_deadline
    ON checkout.orders (payment_deadline)
    WHERE status = 'PENDING_PAYMENT';
