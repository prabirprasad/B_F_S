ALTER TABLE notify.notifications
    DROP CONSTRAINT notify_status_known;

ALTER TABLE notify.notifications
    ADD CONSTRAINT notify_status_known
    CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'DEAD'));

ALTER TABLE notify.notifications
    ADD COLUMN claimed_at TIMESTAMPTZ;
