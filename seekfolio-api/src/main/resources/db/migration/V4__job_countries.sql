-- Every country a posting's location names, ISO 3166-1 alpha-2. The single "country" column stays:
-- it is set only when the location names exactly one and decides what a bare "$" in the pay means.
-- This one feeds the Country filter, so a multi-office posting is found under each of its countries.
ALTER TABLE job ADD COLUMN countries text[] NOT NULL DEFAULT '{}';

UPDATE job SET countries = ARRAY[country::text] WHERE country IS NOT NULL;
