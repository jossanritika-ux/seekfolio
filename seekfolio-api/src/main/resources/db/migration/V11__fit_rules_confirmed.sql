-- Demand-driven crawl (spec 2026-12-21, section 4): a user's fit rules start an emergency crawl only once
-- the user has confirmed them. Existing rows and unconfirmed browser defaults are not confirmed.
ALTER TABLE fit_rules ADD COLUMN confirmed boolean NOT NULL DEFAULT false;
