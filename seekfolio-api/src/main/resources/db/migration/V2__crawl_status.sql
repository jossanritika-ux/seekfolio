-- How the last crawl went. The unique index on a constant allows one row at most, so the
-- table is a single, replaceable status rather than a history.
CREATE TABLE crawl_status (
    -- When the crawl started.
    fetched_at     timestamptz NOT NULL,
    -- Boards ("<provider>:<boardToken>") that could not be read in that crawl.
    failed_sources text[]      NOT NULL DEFAULT '{}'
);

CREATE UNIQUE INDEX crawl_status_single_row ON crawl_status ((true));
