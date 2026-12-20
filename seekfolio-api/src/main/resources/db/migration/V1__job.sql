-- Spec §5.2. One row per job posting, natural key (source, source_job_id).
--
-- id is not a generated surrogate: it is the identifier the site already uses
-- (gh-<token>-<id>, as-<token>-<id>, lv-<token>-<id>) and users' localStorage
-- keys off it, so it is supplied by ingestion and must stay byte-identical.
CREATE TABLE job (
    id               text        PRIMARY KEY,
    source           text        NOT NULL,
    source_job_id    text        NOT NULL,
    company          text        NOT NULL,
    title            text        NOT NULL,
    location         text        NOT NULL,
    workplace        text        NOT NULL,
    -- Role listed only outside the US.
    foreign_only     boolean     NOT NULL DEFAULT false,
    -- ISO 3166-1 alpha-2 country of the posting, or null when it names no single country.
    -- It decides what a bare "$" in the pay means (CA, AU), so it is a content column.
    country          char(2),
    posted_at        timestamptz NOT NULL,
    -- DATE or TIMESTAMP: some sources give a date with no time, and the 24-hour
    -- "Popping up now" window must not claim an hour it was never told.
    posted_precision text        NOT NULL,
    -- https only; the empty string when the source gave no usable link.
    url              text        NOT NULL DEFAULT '',
    -- Untrusted source text with HTML stripped. Plain text, never markup.
    description_text text        NOT NULL DEFAULT '',
    -- All four null together when the posting stated no range. Decimal because
    -- hourly pay has cents; the period says what one amount is paid per.
    salary_min       numeric(14,2),
    salary_max       numeric(14,2),
    salary_currency  text,
    salary_period    text,
    -- The source's own last-modified stamp, read from the list response. Gates
    -- the detail FETCH (spec §5.1) — content_hash gates the WRITE, and cannot
    -- gate the fetch because it covers description_text, which only the detail
    -- response carries. Null where a source supplies no such stamp; that source
    -- then fetches detail every crawl.
    source_updated_at timestamptz,
    -- SHA-256 over the content fields only, excluding last_seen_at and
    -- source_updated_at, so that re-seeing an unchanged posting is a no-op write.
    content_hash     text        NOT NULL,
    first_seen_at    timestamptz NOT NULL,
    last_seen_at     timestamptz NOT NULL,
    -- Null while the posting is still open.
    closed_at        timestamptz,

    CONSTRAINT job_source_job_id_unique UNIQUE (source, source_job_id),
    CONSTRAINT job_posted_precision_valid CHECK (posted_precision IN ('DATE', 'TIMESTAMP')),
    CONSTRAINT job_salary_all_or_nothing CHECK (
        (salary_min IS NULL AND salary_max IS NULL AND salary_currency IS NULL AND salary_period IS NULL)
        OR (salary_min IS NOT NULL AND salary_max IS NOT NULL AND salary_currency IS NOT NULL
            AND salary_period IS NOT NULL)
    ),
    CONSTRAINT job_country_valid CHECK (country ~ '^[A-Z]{2}$'),
    CONSTRAINT job_salary_period_valid CHECK (salary_period IN ('HOUR', 'DAY', 'WEEK', 'MONTH', 'YEAR', 'UNSPECIFIED')),
    CONSTRAINT job_salary_currency_valid CHECK (salary_currency ~ '^[A-Z]{3}$'),
    CONSTRAINT job_salary_range_ordered CHECK (salary_max IS NULL OR salary_max >= salary_min)
);

-- The open-postings query filters on closed_at IS NULL and orders by posted_at.
CREATE INDEX job_closed_at_idx ON job (closed_at);
CREATE INDEX job_posted_at_idx ON job (posted_at DESC);

-- What a source sent for each posting, kept so a better parser can re-read it later without
-- asking the source again. Semantically identical to what was received (jsonb), not byte-identical.
-- One row per posting, replaced on every read. fetched_at drives the Workday refresh.
CREATE TABLE job_raw (
    job_id     text        PRIMARY KEY REFERENCES job (id) ON DELETE CASCADE,
    payload    jsonb       NOT NULL,
    fetched_at timestamptz NOT NULL
);
