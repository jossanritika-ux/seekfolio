-- The places a posting names, as [{"country":"US","region":"Washington","city":"Seattle"}, ...]: country is
-- ISO 3166-1 alpha-2, region and city may be null. This feeds the cascading Country, State/region and City
-- filters. It is part of content_hash, so every row is rewritten with real places on the next crawl.
ALTER TABLE job ADD COLUMN places jsonb NOT NULL DEFAULT '[]';
