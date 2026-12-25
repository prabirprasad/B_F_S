CREATE SCHEMA IF NOT EXISTS payment;

CREATE TABLE payment.payments (
    id                UUID        PRIMARY KEY,
    order_id          UUID        NOT NULL UNIQUE,
    amount            INTEGER     NOT NULL,
    status            TEXT        NOT NULL,
    webhook_attempts  INTEGER     NOT NULL DEFAULT 0,
    next_webhook_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT payment_amount_positive CHECK (amount > 0),
    CONSTRAINT payment_status_known CHECK (status IN ('CREATED', 'SUCCEEDED', 'FAILED', 'REFUNDED'))
);

CREATE INDEX payment_webhook_due
    ON payment.payments (next_webhook_at)
    WHERE next_webhook_at IS NOT NULL;
