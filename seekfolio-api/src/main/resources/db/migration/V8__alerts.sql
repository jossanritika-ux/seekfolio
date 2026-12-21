-- Saved searches and alert emails (spec 2026-12-20, sections 4 and 7).
-- saved_searches.filters is the allow-listed document SearchValidator checked before it was stored.
-- alert_log remembers which job went to which user, so a job is never emailed twice to one user; job_id is
-- the jobs API's id as text with no foreign key, for the same reason as saved_jobs (a posting that is removed
-- must not take the record with it). Both go with the user (ON DELETE CASCADE).
-- A user can switch alerts off ('OFF', which is also what the unsubscribe link sets).

ALTER TABLE users DROP CONSTRAINT users_alert_frequency_check;
ALTER TABLE users ADD CONSTRAINT users_alert_frequency_check
    CHECK (alert_frequency IN ('AFTER_CRAWL', 'DAILY', 'WEEKLY', 'OFF'));

CREATE TABLE saved_searches (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name       text        NOT NULL CHECK (char_length(name) BETWEEN 1 AND 100),
    filters    jsonb       NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE INDEX saved_searches_user_id ON saved_searches (user_id, created_at);

CREATE TABLE alert_log (
    user_id uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id  text        NOT NULL CHECK (char_length(job_id) BETWEEN 1 AND 100),
    sent_at timestamptz NOT NULL,
    PRIMARY KEY (user_id, job_id)
);

-- What an alert run reads: the open postings first seen after a moment.
CREATE INDEX job_open_first_seen_idx ON job (first_seen_at) WHERE closed_at IS NULL;
