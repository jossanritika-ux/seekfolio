-- Accounts (spec 2026-12-20, section 4): who can sign in and how their session is carried.
-- Per-user saved state (profiles, saved jobs, applications, rules, alerts) comes in later migrations and
-- references users(id) ON DELETE CASCADE, so deleting a user deletes everything of theirs.
-- Nothing secret is stored: a login token and a session id are kept only as SHA-256 hashes.

CREATE TABLE users (
    id                uuid        PRIMARY KEY,
    -- Lower-case; the check makes the unique index case-insensitive in effect.
    email             text        NOT NULL UNIQUE CHECK (email = lower(email)),
    email_verified_at timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    last_seen_at      timestamptz,
    alert_frequency   text        NOT NULL DEFAULT 'DAILY' CHECK (alert_frequency IN ('AFTER_CRAWL', 'DAILY', 'WEEKLY')),
    last_alert_at     timestamptz,
    -- Set when the account is being deleted; sessions of a deleted user never resolve.
    deleted_at        timestamptz
);

CREATE TABLE user_identities (
    user_id          uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider         text NOT NULL CHECK (provider IN ('google', 'email')),
    -- Google's stable "sub", or the lower-case address for email sign-in.
    provider_subject text NOT NULL,
    UNIQUE (provider, provider_subject)
);
CREATE INDEX user_identities_user_id ON user_identities (user_id);

CREATE TABLE login_tokens (
    id             uuid        PRIMARY KEY,
    email          text        NOT NULL CHECK (email = lower(email)),
    -- SHA-256 of the token in the emailed link; the token itself is never stored.
    token_hash     bytea       NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    expires_at     timestamptz NOT NULL,
    -- Set on first use; a used token is dead.
    used_at        timestamptz,
    -- The client address that asked for the link (abuse counting only).
    requested_from text        NOT NULL
);
CREATE INDEX login_tokens_expires_at ON login_tokens (expires_at);

CREATE TABLE sessions (
    -- SHA-256 of the cookie value; the cookie value itself is never stored.
    id_hash      bytea       PRIMARY KEY CHECK (octet_length(id_hash) = 32),
    user_id      uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz NOT NULL DEFAULT now(),
    expires_at   timestamptz NOT NULL,
    user_agent   text
);
CREATE INDEX sessions_user_id ON sessions (user_id);
CREATE INDEX sessions_expires_at ON sessions (expires_at);
