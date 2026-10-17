-- Phase R Batch D: multi-user authentication + authorization (additive; V1-V8 untouched).
--
-- app_users: DB-backed accounts. The env-provisioned admin (APP_ADMIN_USER /
-- APP_ADMIN_PASS) is SEEDED here on first boot as the root ADMIN; every other
-- account arrives through signup (OPERATOR by default, promotable by an admin).
-- Password hashes are BCrypt; usernames are unique case-insensitively.
--
-- auth_tokens: opaque session tokens for the UI. Only the SHA-256 hash of the
-- token is stored, so a database leak does not leak usable credentials.
-- Tokens expire (app.auth.token-ttl-hours) and are revoked on logout or
-- password change.

CREATE TABLE IF NOT EXISTS app_users (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(32)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'OPERATOR',
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    last_login_at TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_app_users_username_lower
    ON app_users (LOWER(username));

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_app_users_role') THEN
        ALTER TABLE app_users ADD CONSTRAINT chk_app_users_role
            CHECK (role IN ('ADMIN', 'OPERATOR'));
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS auth_tokens (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT      NOT NULL REFERENCES app_users(id),
    token_hash   VARCHAR(64) NOT NULL UNIQUE,
    created_at   TIMESTAMP   NOT NULL DEFAULT NOW(),
    last_used_at TIMESTAMP,
    expires_at   TIMESTAMP   NOT NULL,
    revoked_at   TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_auth_tokens_user ON auth_tokens (user_id);
