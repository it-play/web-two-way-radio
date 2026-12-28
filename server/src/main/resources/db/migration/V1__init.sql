CREATE TABLE app_user (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    login_id      TEXT NOT NULL UNIQUE,
    name          TEXT NOT NULL,
    department    TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    role          TEXT NOT NULL CHECK (role IN ('ADMIN', 'MEMBER')),
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE session (
    token_hash TEXT PRIMARY KEY,
    user_id    BIGINT NOT NULL REFERENCES app_user (id),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX session_by_user ON session (user_id);

CREATE TABLE channel (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name       TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE channel_member (
    channel_id BIGINT NOT NULL REFERENCES channel (id),
    user_id    BIGINT NOT NULL REFERENCES app_user (id),
    PRIMARY KEY (channel_id, user_id)
);
CREATE INDEX channel_member_by_user ON channel_member (user_id);

CREATE TABLE clip (
    id           UUID PRIMARY KEY,
    channel_id   BIGINT NOT NULL REFERENCES channel (id),
    user_id      BIGINT NOT NULL REFERENCES app_user (id),
    started_at   TIMESTAMPTZ NOT NULL,
    duration_ms  BIGINT NOT NULL,
    mime         TEXT NOT NULL,
    size_bytes   BIGINT NOT NULL,
    text_v1      TEXT,
    text_v2      TEXT,
    summary      TEXT,
    status       TEXT NOT NULL DEFAULT 'UPLOADED' CHECK (status IN ('UPLOADED', 'FAILED', 'DONE')),
    attempts     INT NOT NULL DEFAULT 0,
    last_error   TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ
);
CREATE INDEX clip_history ON clip (channel_id, started_at DESC, id DESC);
CREATE INDEX clip_unprocessed ON clip (created_at) WHERE status = 'UPLOADED';

CREATE TABLE push_subscription (
    endpoint TEXT PRIMARY KEY,
    user_id  BIGINT NOT NULL REFERENCES app_user (id)
);
CREATE INDEX push_subscription_by_user ON push_subscription (user_id);
