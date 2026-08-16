CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE users (
    id                  UUID PRIMARY KEY,
    email               VARCHAR(254) NOT NULL,
    email_normalized    VARCHAR(254) NOT NULL,
    password_hash       VARCHAR(72)  NOT NULL,
    full_name           VARCHAR(120) NOT NULL,
    phone               VARCHAR(20)  NOT NULL,
    status              VARCHAR(20)  NOT NULL,
    failed_attempts     INT          NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_users_email_normalized UNIQUE (email_normalized),
    CONSTRAINT uq_users_phone            UNIQUE (phone),
    CONSTRAINT ck_users_status           CHECK (status IN ('ACTIVE','LOCKED','DISABLED'))
);

CREATE TABLE roles (
    id    SMALLINT PRIMARY KEY,
    name  VARCHAR(20) NOT NULL UNIQUE
);
INSERT INTO roles (id, name) VALUES (1,'RIDER'), (2,'DRIVER'), (3,'ADMIN');

CREATE TABLE user_roles (
    user_id UUID     NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_id SMALLINT NOT NULL REFERENCES roles(id),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE refresh_tokens (
    id            UUID PRIMARY KEY,
    user_id       UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash    CHAR(64)    NOT NULL,
    family_id     UUID        NOT NULL,
    issued_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at    TIMESTAMPTZ NOT NULL,
    used_at       TIMESTAMPTZ,
    revoked_at    TIMESTAMPTZ,
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash)
);
CREATE INDEX ix_refresh_tokens_user   ON refresh_tokens(user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens(family_id);

CREATE TABLE login_attempts (
    id          BIGSERIAL PRIMARY KEY,
    email_norm  VARCHAR(254) NOT NULL,
    ip_address  VARCHAR(45),
    successful  BOOLEAN      NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_attempts_email_time ON login_attempts(email_norm, attempted_at DESC);

CREATE TABLE signing_keys (
    kid          VARCHAR(64) PRIMARY KEY,
    public_pem   TEXT        NOT NULL,
    private_pem  TEXT        NOT NULL,
    algorithm    VARCHAR(10) NOT NULL DEFAULT 'RS256',
    active       BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    retired_at   TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_signing_keys_one_active ON signing_keys(active) WHERE active = TRUE;
