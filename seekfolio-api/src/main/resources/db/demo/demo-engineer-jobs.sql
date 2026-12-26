-- Fictional software engineering postings for the hosted demo, so that choosing "Software Engineer"
-- in the fit rules shows something. Invented companies and text, written and re-runnable the same
-- way as demo-jobs.sql.
--
-- Load it with:  psql "$NEON_URL" -f seekfolio-api/src/main/resources/db/demo/demo-engineer-jobs.sql
BEGIN;

WITH marks (fs, nul) AS (
    -- U+001F field separator, and the NUL + "null" marker Job.contentHashOf writes for a null
    -- field. Written with decode() rather than a '\x..' literal so the result does not depend on
    -- the session's standard_conforming_strings.
    VALUES (decode('1f', 'hex'), decode('006e756c6c', 'hex'))
),
seed (id, source, source_job_id, company, title, location, workplace, foreign_only,
      country, countries, places, posted_at, posted_precision, url, description_text,
      salary_min, salary_max, salary_currency, salary_period) AS (
    VALUES
    (
        'gh-lumenhealth-6102'::text, 'greenhouse:lumenhealth'::text, '6102'::text,
        'Lumen Health'::text, 'Software Engineer II'::text,
        'Seattle, WA, United States'::text, 'Hybrid'::text, false,
        'US'::char(2), ARRAY['US']::text[],
        '[{"country":"US","region":"Washington","city":"Seattle"}]'::jsonb,
        date_trunc('second', now() - interval '3 hours'), 'TIMESTAMP'::text,
        'https://jobs.lumenhealth.example/roles/6102'::text,
        'Lumen Health builds the scheduling and records tools that community clinics run on. This role joins the patient access squad and works across the web app and the services behind it.' || E'\n\n' ||
        'What you will do: build intake and appointment flows in TypeScript and Java, write the SQL behind them, and ship accessibility fixes alongside features. Cross-functional collaboration with design and clinic support is part of every week.' || E'\n\n' ||
        'We are looking for 3+ years of software engineering experience, care for testing, and comfort reading someone else''s code.' || E'\n\n' ||
        'Hybrid in Seattle, two days a week. Visa sponsorship is available for this role.'::text,
        135000.00::numeric(14,2), 165000.00::numeric(14,2), 'USD'::text, 'YEAR'::text
    ),
    (
        'as-fernway-b41c77', 'ashby:fernway', 'b41c77',
        'Fernway', 'Senior Software Engineer',
        'Portland, OR, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Oregon","city":"Portland"}]',
        date_trunc('second', now() - interval '9 hours'), 'TIMESTAMP',
        'https://jobs.fernway.example/roles/b41c77',
        'Fernway helps small growers plan a season and sell what it produces. We are a small remote team and engineers talk to growers directly.' || E'\n\n' ||
        'In this role you will own the order book and forecasting services, design the SQL schema as the product grows, and run experimentation on onboarding. Prototyping with design before building is normal here, and we care about accessibility.' || E'\n\n' ||
        'We are looking for 5+ years of software engineering experience and clear written communication.' || E'\n\n' ||
        'Fully remote within the United States. We are unable to sponsor employment visas for this role at this time.',
        160000.00, 190000.00, 'USD', 'YEAR'
    ),
    (
        'lv-juniperbank-5e20ab', 'lever:juniperbank', '5e20ab',
        'Juniper Bank', 'Software Engineer, Payments',
        'New York, NY, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"New York","city":"New York"}]',
        date_trunc('second', now() - interval '20 hours'), 'TIMESTAMP',
        'https://jobs.juniperbank.example/roles/5e20ab',
        'Juniper Bank is a mid-size retail bank rebuilding its everyday banking app in house. This role joins the payments squad with three engineers and a designer.' || E'\n\n' ||
        'You will build sending money, bill splitting and disputes, from the screen to the ledger. Expect SQL, careful testing, accessibility reviews and cross-functional collaboration with risk and support.' || E'\n\n' ||
        'Requirements: 2+ years of software engineering experience and attention to detail around money.' || E'\n\n' ||
        'Hybrid in Manhattan, three days a week.',
        150000.00, 180000.00, 'USD', 'YEAR'
    ),
    (
        'gh-orbitlabs-7781', 'greenhouse:orbitlabs', '7781',
        'Orbit Labs', 'Staff Software Engineer',
        'Austin, TX, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Texas","city":"Austin"}]',
        date_trunc('second', now() - interval '2 days'), 'TIMESTAMP',
        'https://jobs.orbitlabs.example/roles/7781',
        'Orbit Labs makes observability tooling for small engineering teams. We are a profitable B2B SaaS company of about ninety people.' || E'\n\n' ||
        'As a staff engineer you will take on query performance and alert routing, set technical direction, and help the team use our design systems well. You will write a lot of SQL and judge changes with A/B testing.' || E'\n\n' ||
        'We expect 8+ years of software engineering experience, some of it on data-heavy products.' || E'\n\n' ||
        'Hybrid in Austin, three days a week.',
        200000.00, 235000.00, 'USD', 'YEAR'
    ),
    (
        'as-pinewood-c90d12', 'ashby:pinewood', 'c90d12',
        'Pinewood', 'Software Engineer',
        'Denver, CO, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Colorado","city":"Denver"}]',
        date_trunc('second', now() - interval '3 days'), 'DATE',
        'https://jobs.pinewood.example/roles/c90d12',
        'Pinewood builds permitting and inspection software for small municipalities. Inspectors use it on a phone in the field.' || E'\n\n' ||
        'You will build offline-friendly forms and the services that sync them. Accessibility matters because public bodies require it, and you will work with SQL and cross-functional collaboration with our support team.' || E'\n\n' ||
        'We are looking for 2+ years of software engineering experience.' || E'\n\n' ||
        'Remote, with a little travel each quarter.',
        NULL, NULL, NULL, NULL
    ),
    (
        'lv-marlow-8c31', 'lever:marlow', '8c31',
        'Marlow', 'Frontend Software Engineer',
        'Chicago, IL, United States', 'On-site', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Illinois","city":"Chicago"}]',
        date_trunc('second', now() - interval '5 days'), 'TIMESTAMP',
        'https://jobs.marlow.example/roles/8c31',
        'Marlow sells home goods online and is rebuilding its storefront. The frontend team is small and ships daily.' || E'\n\n' ||
        'You will turn Figma designs into fast, accessible pages, extend our design systems, and run A/B testing on checkout. Visual design sense is welcome.' || E'\n\n' ||
        'Requirements: 3+ years of frontend software engineering experience and solid accessibility knowledge.' || E'\n\n' ||
        'On-site in Chicago. We can sponsor visas for this role.',
        130000.00, 155000.00, 'USD', 'YEAR'
    ),
    (
        'gh-harborloop-2290', 'greenhouse:harborloop', '2290',
        'Harbor Loop', 'Backend Software Engineer',
        'Toronto, ON, Canada', 'Hybrid', false,
        'CA', ARRAY['CA'],
        '[{"country":"CA","region":"Ontario","city":"Toronto"}]',
        date_trunc('second', now() - interval '6 days'), 'TIMESTAMP',
        'https://jobs.harborloop.example/roles/2290',
        'Harbor Loop coordinates deliveries for independent grocers. Our backend keeps thousands of stops on schedule.' || E'\n\n' ||
        'You will design APIs, tune SQL, and improve the B2B SaaS dashboard that dispatchers use. Cross-functional collaboration with operations is constant, and experimentation guides what we build.' || E'\n\n' ||
        'We are looking for 4+ years of software engineering experience.' || E'\n\n' ||
        'Hybrid in Toronto, two days a week.',
        140000.00, 170000.00, 'CAD', 'YEAR'
    ),
    (
        'as-cedarworks-4f6e88', 'ashby:cedarworks', '4f6e88',
        'Cedarworks', 'Software Engineer, Mobile',
        'Vancouver, BC, Canada', 'Remote', false,
        'CA', ARRAY['CA'],
        '[{"country":"CA","region":"British Columbia","city":"Vancouver"}]',
        date_trunc('second', now() - interval '8 days'), 'DATE',
        'https://jobs.cedarworks.example/roles/4f6e88',
        'Cedarworks makes job-site tools for small builders. The mobile app is where crews log their day.' || E'\n\n' ||
        'You will build features for iOS and Android, work from Figma, take part in usability testing, and keep accessibility in mind for people wearing gloves in bright sun.' || E'\n\n' ||
        'We expect 3+ years of software engineering experience with mobile apps.' || E'\n\n' ||
        'Remote within Canada.',
        135000.00, 160000.00, 'CAD', 'YEAR'
    )
),
hashed AS (
    SELECT s.*,
           encode(sha256(
               convert_to(s.company, 'UTF8') || m.fs
            || convert_to(s.title, 'UTF8') || m.fs
            || convert_to(s.location, 'UTF8') || m.fs
            || convert_to(s.workplace, 'UTF8') || m.fs
            || convert_to(s.foreign_only::text, 'UTF8') || m.fs
            || coalesce(convert_to(s.country::text, 'UTF8'), m.nul) || m.fs
            || convert_to(array_to_string(s.countries, ','), 'UTF8') || m.fs
            || convert_to(jsonb_array_length(s.places)::text, 'UTF8') || m.fs
            || coalesce(p.bytes, ''::bytea)
            || convert_to(to_char(s.posted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'), 'UTF8') || m.fs
            || convert_to(s.posted_precision, 'UTF8') || m.fs
            || convert_to(s.url, 'UTF8') || m.fs
            || convert_to(s.description_text, 'UTF8') || m.fs
            || CASE WHEN s.salary_min IS NULL THEN m.nul || m.fs
                    ELSE convert_to(s.salary_min::text, 'UTF8') || m.fs
                      || convert_to(s.salary_max::text, 'UTF8') || m.fs
                      || convert_to(s.salary_currency, 'UTF8') || m.fs
                      || convert_to(s.salary_period, 'UTF8') || m.fs
               END
           ), 'hex') AS content_hash
    FROM seed s
    CROSS JOIN marks m
    -- Each place contributes its country, region and city, in array order, exactly as
    -- Job.contentHashOf walks the list.
    LEFT JOIN LATERAL (
        SELECT string_agg(
                   coalesce(convert_to(e.value ->> 'country', 'UTF8'), m.nul) || m.fs
                || coalesce(convert_to(e.value ->> 'region', 'UTF8'), m.nul) || m.fs
                || coalesce(convert_to(e.value ->> 'city', 'UTF8'), m.nul) || m.fs,
                   ''::bytea ORDER BY e.ord) AS bytes
        FROM jsonb_array_elements(s.places) WITH ORDINALITY AS e (value, ord)
    ) p ON true
)
INSERT INTO job (id, source, source_job_id, company, title, location, workplace, foreign_only,
                 country, countries, places, posted_at, posted_precision, url, description_text,
                 salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                 content_hash, first_seen_at, last_seen_at, closed_at)
SELECT id, source, source_job_id, company, title, location, workplace, foreign_only,
       country, countries, places, posted_at, posted_precision, url, description_text,
       salary_min, salary_max, salary_currency, salary_period, posted_at,
       content_hash, posted_at, now(), NULL
FROM hashed
ON CONFLICT (source, source_job_id) DO NOTHING;

COMMIT;
