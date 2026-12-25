CREATE SCHEMA IF NOT EXISTS notify;

CREATE TABLE notify.notifications (
    id              UUID        PRIMARY KEY,
    event_id        UUID        NOT NULL UNIQUE,
    user_id         TEXT,
    order_id        TEXT,
    reservation_id  TEXT,
    channel         TEXT        NOT NULL,
    template        TEXT        NOT NULL,
    status          TEXT        NOT NULL,
    attempts        INTEGER     NOT NULL DEFAULT 0,
    last_error      TEXT,
    source_topic    TEXT        NOT NULL,
    payload         JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ,
    CONSTRAINT notify_status_known CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'DEAD')),
    CONSTRAINT notify_attempts_non_negative CHECK (attempts >= 0)
);

CREATE TABLE notify.processed_events (
    event_id      UUID        PRIMARY KEY,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX notify_notifications_status
    ON notify.notifications (status, created_at);

CREATE INDEX notify_notifications_order
    ON notify.notifications (order_id)
    WHERE order_id IS NOT NULL;

CREATE INDEX notify_notifications_reservation
    ON notify.notifications (reservation_id)
    WHERE reservation_id IS NOT NULL;
