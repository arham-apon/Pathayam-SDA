CREATE TABLE notifications (
    id           UUID PRIMARY KEY,
    user_id      UUID         NOT NULL,
    channel      VARCHAR(10)  NOT NULL,
    template     VARCHAR(60)  NOT NULL,
    title        VARCHAR(160) NOT NULL,
    body         VARCHAR(500) NOT NULL,
    data         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    status       VARCHAR(12)  NOT NULL,
    read_at      TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at      TIMESTAMPTZ,
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(500),
    CONSTRAINT ck_notif_channel CHECK (channel IN ('PUSH','SMS','EMAIL','IN_APP')),
    CONSTRAINT ck_notif_status  CHECK (status  IN ('PENDING','SENT','FAILED'))
);
CREATE INDEX ix_notifications_user_created ON notifications(user_id, created_at DESC);
CREATE INDEX ix_notifications_unread       ON notifications(user_id) WHERE read_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE notification_log (
    id            BIGSERIAL PRIMARY KEY,
    notification_id UUID     REFERENCES notifications(id) ON DELETE CASCADE,
    event_type    VARCHAR(60) NOT NULL,
    detail        VARCHAR(500),
    logged_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
