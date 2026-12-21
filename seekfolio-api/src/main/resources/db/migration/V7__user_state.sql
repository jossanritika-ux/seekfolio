-- Per-user saved state (spec 2026-12-20, section 4): the profile, the fit rules, saved jobs and
-- applications. Every row belongs to one user and goes with them (ON DELETE CASCADE); every query in
-- JdbcStateRepository is scoped by user_id, so one user's id never reaches another user's row.
-- job_id is the jobs API's id as text with no foreign key: a posting that closes or is removed must not
-- take a user's saved job or application history with it.

CREATE TABLE profiles (
    user_id    uuid        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    data       jsonb       NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE fit_rules (
    user_id    uuid        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    version    int         NOT NULL CHECK (version >= 1),
    data       jsonb       NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE saved_jobs (
    user_id  uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id   text        NOT NULL CHECK (char_length(job_id) BETWEEN 1 AND 100),
    saved_at timestamptz NOT NULL,
    PRIMARY KEY (user_id, job_id)
);

CREATE TABLE applications (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id     text        NOT NULL CHECK (char_length(job_id) BETWEEN 1 AND 100),
    status     text        NOT NULL CHECK (char_length(status) BETWEEN 1 AND 40),
    timeline   jsonb       NOT NULL DEFAULT '[]'::jsonb,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX applications_user_id ON applications (user_id, created_at);
