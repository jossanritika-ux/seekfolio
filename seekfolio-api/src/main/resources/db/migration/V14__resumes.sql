-- A user's resume as the text lines extracted in the browser (spec 2026-12-27): {"lines": [...], "fileName": "..."}.
-- The original file is never uploaded or stored. One row per user, replaced whole, and gone with the user
-- (ON DELETE CASCADE); every query in JdbcStateRepository is scoped by user_id.

CREATE TABLE resumes (
    user_id    uuid        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    data       jsonb       NOT NULL,
    updated_at timestamptz NOT NULL
);
