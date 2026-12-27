-- What a user has agreed to, and when (spec 2026-12-27): one row per user and purpose, the policy version
-- shown at the time, and when it was withdrawn (NULL while it stands). Giving it again replaces the row.
-- 'terms' is the Terms and Privacy Notice (with the 18+ confirmation); 'resume_storage' is keeping the text
-- of the user's resume. The rows go with the user (ON DELETE CASCADE); every query in JdbcStateRepository
-- is scoped by user_id.

CREATE TABLE consents (
    user_id        uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purpose        text        NOT NULL CHECK (purpose IN ('terms', 'resume_storage')),
    policy_version text        NOT NULL CHECK (char_length(policy_version) BETWEEN 1 AND 32),
    granted_at     timestamptz NOT NULL,
    withdrawn_at   timestamptz,
    PRIMARY KEY (user_id, purpose)
);
