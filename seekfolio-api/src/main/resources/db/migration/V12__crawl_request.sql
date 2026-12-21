-- Demand-driven crawl (spec 2026-12-21, section 4): the queue between the serving API and the crawl worker.
-- The API only inserts a request; the worker (SEEKFOLIO_MODE=crawl-worker) is the only process that fetches a
-- board. A request holds the titles and places the user asked for and how far the worker got. It says nothing
-- else about the user, and finished requests are deleted after 30 days (credential cleanup).

CREATE TABLE crawl_request (
    id             uuid        PRIMARY KEY,
    user_id        uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    titles         jsonb       NOT NULL,
    places         jsonb       NOT NULL,
    -- Of the titles and places alone (shared.CrawlRequests.Demand.fingerprint), so a repeat is recognised.
    fingerprint    text        NOT NULL,
    status         text        NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    boards_planned integer     NOT NULL DEFAULT 0,
    boards_done    integer     NOT NULL DEFAULT 0,
    jobs_added     integer     NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL,
    started_at     timestamptz,
    finished_at    timestamptz
);

-- One open request per user: a second one cannot be queued while the first is waiting or running.
CREATE UNIQUE INDEX crawl_request_one_open ON crawl_request (user_id) WHERE status IN ('QUEUED', 'RUNNING');
CREATE INDEX crawl_request_user_created ON crawl_request (user_id, created_at DESC);
CREATE INDEX crawl_request_queue ON crawl_request (created_at) WHERE status = 'QUEUED';
CREATE INDEX crawl_request_finished ON crawl_request (finished_at) WHERE finished_at IS NOT NULL;

-- What the worker did for a request, one row per board it came to. A skipped board (locked, read recently, no
-- longer crawlable) is told apart from a failed one; only boards that were not skipped count to the hourly cap.
CREATE TABLE crawl_request_board (
    request_id  uuid        NOT NULL REFERENCES crawl_request (id) ON DELETE CASCADE,
    board_id    text        NOT NULL,
    company     text        NOT NULL,
    logo_domain text,
    ok          boolean     NOT NULL,
    skipped     boolean     NOT NULL DEFAULT false,
    jobs_found  integer     NOT NULL DEFAULT 0,
    finished_at timestamptz NOT NULL,
    PRIMARY KEY (request_id, board_id)
);
CREATE INDEX crawl_request_board_finished ON crawl_request_board (finished_at) WHERE NOT skipped;
