-- Demand-driven crawl (spec 2026-12-21, section 5): companies a probe found on none of the four providers, so
-- the same company is not tried again for 30 days. The key is the company name, trimmed and lower-cased.
CREATE TABLE board_probe_miss (
    company   text        PRIMARY KEY,
    probed_at timestamptz NOT NULL
);
