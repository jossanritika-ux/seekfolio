-- The registry of job boards. The YAML list (seekfolio.ingest.boards) is only the seed source: BoardSeeder
-- inserts what is missing at start-up and never resets a row an operator or the crawl has changed.
CREATE TABLE board (
    id                   uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- greenhouse, ashby, lever or workday; the token is the board's id there, used in request URLs.
    provider             text        NOT NULL CHECK (provider IN ('greenhouse', 'ashby', 'lever', 'workday')),
    token                text        NOT NULL CHECK (token ~ '^[A-Za-z0-9_-]{1,64}$'),
    -- The three parts of a Workday career-site address; null for every other provider.
    workday_host         text,
    workday_tenant       text,
    workday_site         text,
    company              text        NOT NULL,
    logo_domain          text,
    -- Only ACTIVE boards are crawled and allowed through the polite HTTP client.
    status               text        NOT NULL DEFAULT 'ACTIVE'
                                     CHECK (status IN ('NEW', 'ACTIVE', 'PAUSED', 'DISABLED', 'DO_NOT_COLLECT')),
    tier                 text        NOT NULL DEFAULT 'WARM' CHECK (tier IN ('HOT', 'WARM', 'COLD')),
    last_crawled_at      timestamptz,
    last_success_at      timestamptz,
    consecutive_failures int         NOT NULL DEFAULT 0,
    open_jobs            int,
    countries            text[]      NOT NULL DEFAULT '{}',
    families             text[]      NOT NULL DEFAULT '{}',
    avg_list_bytes       bigint,
    size_cap_bytes       bigint,
    last_demanded_at     timestamptz,
    discovered_by        text        NOT NULL DEFAULT 'SEED' CHECK (discovered_by IN ('SEED', 'PROBE')),
    created_at           timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (provider, token),
    CHECK ((provider = 'workday') = (workday_host IS NOT NULL AND workday_tenant IS NOT NULL AND workday_site IS NOT NULL))
);
