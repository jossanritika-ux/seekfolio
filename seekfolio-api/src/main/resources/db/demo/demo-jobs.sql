-- Fictional job postings for the hosted demo.
--
-- The hosted demo shows invented postings at invented companies, so no employer's
-- copyrighted posting text and no job board's terms are involved. The app cannot tell
-- these rows from crawled ones: they are ordinary `job` rows, written the way ingestion
-- writes them, and nothing in the application reads this file.
--
-- Load it with:  psql "$NEON_URL" -f seekfolio-api/src/main/resources/db/demo/demo-jobs.sql
--
-- Re-runnable: one transaction, ON CONFLICT (source, source_job_id) DO NOTHING, so a second
-- run adds nothing and rewrites nothing. To refresh the timestamps instead, delete the rows
-- first (DELETE FROM job WHERE source LIKE '%:lumenhealth' ... ) and load again.
--
-- Timestamps are relative to load time, never hardcoded, so the demo never looks stale.
-- Three postings land inside the last 24 hours — the Today page's sliding row shows the
-- last 24 hours and only falls back to the last 7 days when that window is empty — and
-- those three carry TIMESTAMP precision and "Product Designer" titles, because a date-only
-- posting is excluded from a 24-hour window and the default title filter is Product
-- Designer / UX Designer.
--
-- content_hash is computed here, in SQL, by the same recipe as Job.contentHashOf: SHA-256
-- over the content fields, each followed by U+001F, a null field written as NUL + "null".
-- The canonical form is built as bytea rather than text because PostgreSQL text cannot hold
-- a NUL byte. posted_at is truncated to the second so that its canonical spelling matches
-- Instant.toString() exactly. A later real crawl of a real board therefore compares hashes
-- sanely instead of rewriting these rows on sight.
--
-- url uses the IANA-reserved .example TLD, which never resolves: the links are visibly
-- fictional rather than pointing at a real site. Set them to '' instead if you would rather
-- the app say "This posting has no safe link".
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
    -- Within the last 24 hours (three rows, TIMESTAMP precision, Product Designer titles).
    (
        'gh-lumenhealth-4418'::text, 'greenhouse:lumenhealth'::text, '4418'::text,
        'Lumen Health'::text, 'Product Designer II'::text,
        'Seattle, WA, United States'::text, 'Hybrid'::text, false,
        'US'::char(2), ARRAY['US']::text[],
        '[{"country":"US","region":"Washington","city":"Seattle"}]'::jsonb,
        date_trunc('second', now() - interval '5 hours'), 'TIMESTAMP'::text,
        'https://jobs.lumenhealth.example/roles/4418'::text,
        'Lumen Health builds the scheduling and records tools that community clinics run on. '
        'Our product team of nine designers and researchers works alongside clinicians to make '
        'care coordination feel calm instead of frantic. This role sits on the patient access '
        'squad, owning the intake and appointment flows end to end.' || E'\n\n' ||
        'What you will do: design intake, triage and appointment journeys in Figma; build '
        'prototyping artefacts that let clinic staff try a flow before we build it; extend our '
        'shared design systems so a new screen is assembled rather than drawn from scratch; and '
        'partner with our researcher on usability testing rounds every sprint.' || E'\n\n' ||
        'What we are looking for: 3+ years of product design experience shipping software with '
        'engineers, fluency in Figma, comfort with interaction design for dense data, and real '
        'care about accessibility. Healthcare experience is welcome but not required.' || E'\n\n' ||
        'Hybrid in Seattle, two days a week in our Pioneer Square office. Visa sponsorship is '
        'available for this role.'::text,
        125000.00::numeric(14,2), 150000.00::numeric(14,2), 'USD'::text, 'YEAR'::text
    ),
    (
        'as-fernway-7d21a0', 'ashby:fernway', '7d21a0',
        'Fernway', 'Senior Product Designer',
        'Portland, OR, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Oregon","city":"Portland"}]'::jsonb,
        date_trunc('second', now() - interval '11 hours'), 'TIMESTAMP',
        'https://jobs.fernway.example/postings/7d21a0',
        'Fernway helps small growers plan a season and sell what it produces. We are a '
        'twenty-eight person company, remote across the United States, and design has a seat in '
        'every product decision. You would be our third designer and the first senior one.'
        || E'\n\n' ||
        'In this role you will own the planning side of the product: the season planner, the '
        'yield forecast and the order book. Expect to run discovery with growers, turn what you '
        'hear into wireframing and prototyping work, and carry a flow from a rough sketch '
        'through to the shipped screens. You will also help us grow a real design system out of '
        'the component library we have today.' || E'\n\n' ||
        'We are looking for 5+ years of experience designing product software, strong Figma '
        'craft, confidence running user research without a dedicated researcher, and the written '
        'communication a remote team runs on. Cross-functional collaboration with engineers and '
        'support is most of the job.' || E'\n\n' ||
        'Fully remote within the United States. We are unable to sponsor employment visas for '
        'this role at this time.',
        150000.00, 180000.00, 'USD', 'YEAR'
    ),
    (
        'lv-juniperbank-91f3c2', 'lever:juniperbank', '91f3c2',
        'Juniper Bank', 'Product Designer',
        'New York, NY, United States', 'On-site', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"New York","city":"New York"}]'::jsonb,
        date_trunc('second', now() - interval '19 hours'), 'TIMESTAMP',
        'https://jobs.juniperbank.example/openings/91f3c2',
        'Juniper Bank is a mid-size retail bank rebuilding its everyday banking app in house. '
        'The design group is twelve people across product, research and content, and this role '
        'joins the payments squad.' || E'\n\n' ||
        'You will design the flows people use most: sending money, splitting a bill, disputing '
        'a charge. Regulated products put real constraints on a screen, so the interesting work '
        'is making a required disclosure feel like part of the flow rather than a wall of text. '
        'You will prototype in Figma, sit in on usability testing, and work from our design '
        'systems library alongside four engineers.' || E'\n\n' ||
        'Requirements: 2+ years of design experience on a product team, a portfolio showing '
        'flows and not just screens, Figma fluency, and attention to accessibility — our '
        'customers include a lot of people using a screen reader or a very large font size.'
        || E'\n\n' ||
        'On-site in Manhattan, five days a week, with a mid-town office and a commuter benefit.',
        140000.00, 165000.00, 'USD', 'YEAR'
    ),
    -- The last ten days.
    (
        'gh-orbitlabs-5120', 'greenhouse:orbitlabs', '5120',
        'Orbit Labs', 'Staff Designer',
        'Austin, TX, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Texas","city":"Austin"}]'::jsonb,
        date_trunc('second', now() - interval '2 days 3 hours'), 'TIMESTAMP',
        'https://jobs.orbitlabs.example/roles/5120',
        'Orbit Labs makes observability tooling for small engineering teams. We are a B2B SaaS '
        'company of about ninety people, profitable, and we sell to the engineers who use the '
        'product. Design here is close to the metal.' || E'\n\n' ||
        'As a staff designer you will not run a team. You will take the hardest problems in the '
        'product — query building, alert routing, the shape of a dashboard — and get them to a '
        'place the whole product org can build on. That means interaction design at a level of '
        'detail most roles never reach, prototyping to argue a point, and the design systems '
        'work that keeps thirty screens coherent.' || E'\n\n' ||
        'We expect 8+ years of product design experience, at least some of it on developer or '
        'data-heavy tools, and the ability to read enough SQL to know what a query screen is '
        'actually asking of someone. Experimentation and A/B testing inform our roadmap, so '
        'comfort with numbers helps.' || E'\n\n' ||
        'Hybrid in Austin: three days a week in the office on Rainey Street.',
        185000.00, 215000.00, 'USD', 'YEAR'
    ),
    (
        'as-pinewood-3a09bd', 'ashby:pinewood', '3a09bd',
        'Pinewood', 'UX Researcher',
        'Denver, CO, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Colorado","city":"Denver"}]'::jsonb,
        date_trunc('second', now() - interval '3 days'), 'DATE',
        'https://jobs.pinewood.example/careers/3a09bd',
        'Pinewood builds permitting and inspection software for small municipalities. Our users '
        'are building inspectors, clerks and the residents who have to deal with both, which '
        'makes research unusually valuable and unusually hard to schedule.' || E'\n\n' ||
        'You will be our second researcher. Expect a mix of generative user research in the '
        'field — riding along on inspections, sitting at a permit counter — and evaluative '
        'usability studies on the flows we are about to ship. You will own the research '
        'repository, run a regular readout, and teach designers to moderate their own sessions.'
        || E'\n\n' ||
        'We are looking for 4+ years of applied research experience in a product organisation, '
        'fluency with both interview and usability testing methods, and the judgement to pick '
        'the cheap method when the expensive one would not change the decision. You should be '
        'comfortable presenting an unwelcome finding to the people who shipped the thing.'
        || E'\n\n' ||
        'Remote, with about a week of travel each quarter. Cross-functional collaboration with '
        'design, product and our government relations team is a large part of the role.',
        NULL, NULL, NULL, NULL
    ),
    (
        'lv-marlow-4471', 'lever:marlow', '4471',
        'Marlow', 'Product Designer',
        'Chicago, IL, United States', 'On-site', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Illinois","city":"Chicago"}]'::jsonb,
        date_trunc('second', now() - interval '4 days 6 hours'), 'TIMESTAMP',
        'https://jobs.marlow.example/openings/4471',
        'Marlow runs a marketplace for commercial kitchen equipment — new, used and leased. '
        'Buyers are chefs and operators who are usually standing in a kitchen when they open '
        'the app, so clarity beats cleverness every time.' || E'\n\n' ||
        'This role covers the buyer experience: search, listing detail, financing and checkout. '
        'You will work with two engineers and a product manager, move quickly from wireframing '
        'to a clickable prototype, and watch real operators use what you made in our monthly '
        'usability research sessions. Our design systems library is young and you will help '
        'shape it.' || E'\n\n' ||
        'Requirements: 3+ years of experience designing consumer or marketplace products, '
        'strong Figma skills, and a portfolio that shows how you decide, not only what you '
        'shipped. Visual design craft matters here: a listing photo and a price are most of the '
        'screen.' || E'\n\n' ||
        'On-site in our West Loop studio. We do not sponsor work visas for this position.',
        118000.00, 140000.00, 'USD', 'YEAR'
    ),
    (
        'gh-northstarstudio-2288', 'greenhouse:northstarstudio', '2288',
        'Northstar Studio', 'Design Lead',
        'Brooklyn, NY, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"New York","city":"Brooklyn"}]'::jsonb,
        date_trunc('second', now() - interval '5 days'), 'DATE',
        'https://jobs.northstarstudio.example/roles/2288',
        'Northstar Studio makes tools for independent makers: a shop front, an order queue and '
        'the accounting that comes with selling things you made yourself. Accessible, '
        'affordable tooling for small businesses is the whole point of the company.'
        || E'\n\n' ||
        'We are hiring a design lead for a team of four designers. You will spend roughly half '
        'your time on craft — reviewing work, setting the bar, doing interaction design on the '
        'hardest flows — and half on the team: hiring, growth plans, and arguing design''s case '
        'in roadmap planning. This is a lead role, not a manager-only role; we expect you in '
        'Figma most weeks.' || E'\n\n' ||
        'You should bring 7+ years of product design experience with at least two leading or '
        'mentoring other designers, a track record of accessibility work you can talk about '
        'concretely, and fluency with design systems at a scale where consistency starts to pay '
        'for itself.' || E'\n\n' ||
        'Hybrid in Brooklyn, two days a week in the Gowanus studio.',
        175000.00, 200000.00, 'USD', 'YEAR'
    ),
    (
        'as-tidepoollabs-6f12c4', 'ashby:tidepoollabs', '6f12c4',
        'Tidepool Labs', 'Product Designer',
        'Toronto, ON, Canada', 'Remote', true,
        'CA', ARRAY['CA'],
        '[{"country":"CA","region":"Ontario","city":"Toronto"}]'::jsonb,
        date_trunc('second', now() - interval '3 days 8 hours'), 'TIMESTAMP',
        'https://jobs.tidepoollabs.example/postings/6f12c4',
        'Tidepool Labs builds water-quality monitoring software for municipal utilities and '
        'conservation authorities. Our customers are the people who decide whether a beach '
        'opens tomorrow, and our product is the dashboard they decide from.' || E'\n\n' ||
        'You will design the sensor-to-decision path: how a reading arrives, how an anomaly '
        'gets flagged, and how a technician in a truck confirms or dismisses it on a phone. '
        'Expect interaction design on time-series data, prototyping in Figma to test a chart '
        'before we build it, and close work with our data engineers.' || E'\n\n' ||
        'We are looking for 3+ years of product design experience, Figma fluency, comfort '
        'designing for both a desktop console and a field phone, and the patience for customer '
        'research with people who have twenty minutes between site visits. Experience with '
        'design systems is a plus.' || E'\n\n' ||
        'Remote within Canada. This posting is for our Toronto entity and we are not able to '
        'sponsor a visa for it.',
        115000.00, 140000.00, 'CAD', 'YEAR'
    ),
    (
        'lv-kestrelworks-8830', 'lever:kestrelworks', '8830',
        'Kestrel Works', 'Senior Product Designer',
        'Vancouver, BC, Canada', 'Hybrid', true,
        'CA', ARRAY['CA'],
        '[{"country":"CA","region":"British Columbia","city":"Vancouver"}]'::jsonb,
        date_trunc('second', now() - interval '6 days 2 hours'), 'TIMESTAMP',
        'https://jobs.kestrelworks.example/openings/8830',
        'Kestrel Works makes planning software for film and television production — call '
        'sheets, locations, crew scheduling. Production is chaotic by nature and our job is to '
        'be the one calm surface in it.' || E'\n\n' ||
        'As a senior designer you will own scheduling: the board, the conflicts, and the '
        'notification that tells four hundred people the call time moved. You will work in '
        'Figma, lean hard on prototyping because a schedule change is impossible to judge from '
        'a static screen, and contribute to the design systems work our two product teams '
        'share.' || E'\n\n' ||
        'Requirements: 5+ years of design experience shipping complex software, strong '
        'interaction design judgement, and the ability to run your own usability testing. '
        'Production experience is a nice story but not a requirement.' || E'\n\n' ||
        'Hybrid in Vancouver, three days a week in our Mount Pleasant office. Visa sponsorship '
        'is available for candidates relocating within Canada.',
        130000.00, 160000.00, 'CAD', 'YEAR'
    ),
    (
        'gh-commonground-7705', 'greenhouse:commonground', '7705',
        'Common Ground', 'Product Designer II',
        'Remote — United States or Canada', 'Remote', false,
        NULL, ARRAY['CA', 'US'],
        '[{"country":"CA","region":null,"city":null},{"country":"US","region":null,"city":null}]'::jsonb,
        date_trunc('second', now() - interval '4 days 1 hour'), 'TIMESTAMP',
        'https://jobs.commonground.example/roles/7705',
        'Common Ground is a scheduling and facilitation tool for community organisations: '
        'tenant unions, mutual aid groups, neighbourhood associations. Our users are '
        'volunteers, which means every extra step in a flow costs us a real person.'
        || E'\n\n' ||
        'This role covers the organiser experience — creating an event, chasing RSVPs, running '
        'the meeting and writing up what was decided. You will do wireframing early and often, '
        'test with volunteer organisers over video, and work within the design systems '
        'foundation our team laid down last year.' || E'\n\n' ||
        'We want 3+ years of product design experience, Figma fluency, and genuine '
        'accessibility practice — a meaningful share of our users are on old devices, slow '
        'connections or a screen reader. Experience with cross-functional collaboration on a '
        'small team matters more than experience at a large one.' || E'\n\n' ||
        'Remote in the United States or Canada. We hire through an employer of record in both '
        'countries.',
        120000.00, 150000.00, 'USD', 'YEAR'
    ),
    (
        'as-alderstudio-1193ef', 'ashby:alderstudio', '1193ef',
        'Alder Studio', 'UX Researcher, Contract',
        'Oakland, CA, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"California","city":"Oakland"}]'::jsonb,
        date_trunc('second', now() - interval '7 days'), 'DATE',
        'https://jobs.alderstudio.example/careers/1193ef',
        'Alder Studio is a fifteen-person product studio. We take on two or three client '
        'engagements at a time, mostly civic technology and climate, and we staff them like a '
        'real product team rather than an agency.' || E'\n\n' ||
        'This is a six-month contract to support two engagements. You will scope and run '
        'generative user research at the start of a project and usability studies as the '
        'designs firm up, and you will hand the client something they can keep using after we '
        'leave. Recruiting, moderating, synthesis and the readout are all yours.' || E'\n\n' ||
        'We are looking for 5+ years of research experience, comfort switching methods when the '
        'question changes, and the consulting instinct to tell a client when their question is '
        'the wrong one. Cross-functional collaboration with designers and engineers who are '
        'moving fast is the daily reality.' || E'\n\n' ||
        'Hybrid in Oakland, two days a week in the studio. Paid hourly, forty hours a week, '
        'six months with the option to extend.',
        68.00, 85.00, 'USD', 'HOUR'
    ),
    (
        'lv-lanternhealth-5562', 'lever:lanternhealth', '5562',
        'Lantern Health', 'Product Designer',
        'Boston, MA, United States', 'On-site', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Massachusetts","city":"Boston"}]'::jsonb,
        date_trunc('second', now() - interval '8 days 4 hours'), 'TIMESTAMP',
        'https://jobs.lanternhealth.example/openings/5562',
        'Lantern Health runs a care navigation service for people managing a long-term '
        'condition. Half our product is the member app and half is the console our nurses work '
        'in; this role touches both.' || E'\n\n' ||
        'You will design the hand-off between them — what a member reports, what a nurse sees, '
        'and what comes back. Expect a lot of interaction design on messaging and care plans, '
        'prototyping in Figma, and regular usability testing with members who are not feeling '
        'their best, which changes how you write every label.' || E'\n\n' ||
        'Requirements: 3+ years of product design experience, Figma fluency, and demonstrated '
        'accessibility work. We will take a designer who has never touched healthcare over one '
        'who has stopped asking questions about it.' || E'\n\n' ||
        'On-site in Boston, in our Fort Point office, with a hybrid arrangement available after '
        'six months.',
        130000.00, 155000.00, 'USD', 'YEAR'
    ),
    (
        'gh-northwind-9041', 'greenhouse:northwind', '9041',
        'Northwind', 'Design Systems Designer',
        'Minneapolis, MN, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Minnesota","city":"Minneapolis"}]'::jsonb,
        date_trunc('second', now() - interval '9 days 5 hours'), 'TIMESTAMP',
        'https://jobs.northwind.example/roles/9041',
        'Northwind operates logistics software for regional freight carriers. Six product teams '
        'ship into one application, and right now they each solve the same problems slightly '
        'differently.' || E'\n\n' ||
        'We are hiring a designer to own the design system: the component library, the tokens, '
        'the documentation, and the unglamorous work of migrating screens onto it. You will '
        'pair with our front-end engineers on the code side of each component, set the '
        'accessibility bar and make sure it is actually met, and run office hours so product '
        'designers are not blocked waiting on you.' || E'\n\n' ||
        'We are looking for 5+ years of design experience with at least two spent on a design '
        'system, real Figma library skills — variables, modes, the whole apparatus — and enough '
        'front-end literacy to read a component''s implementation. Visual design judgement '
        'matters: you are setting defaults everyone inherits.' || E'\n\n' ||
        'Fully remote in the United States, with two team gatherings a year in Minneapolis.',
        NULL, NULL, NULL, NULL
    ),
    (
        'as-haven-2367ab', 'ashby:haven', '2367ab',
        'Haven', 'Senior Product Designer',
        'Seattle, WA, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Washington","city":"Seattle"}]'::jsonb,
        date_trunc('second', now() - interval '6 days 9 hours'), 'TIMESTAMP',
        'https://jobs.haven.example/postings/2367ab',
        'Haven is making complex logistics feel simple. We sell to third-party warehouses — the '
        'operators who store and ship other companies'' inventory — and our product runs the '
        'floor: receiving, putaway, picking, shipping.' || E'\n\n' ||
        'As a senior designer you will own the warehouse floor experience, which is mostly '
        'handheld scanners and mostly people who will never read a tooltip. The craft is in '
        'interaction design under constraints: one hand free, gloves on, a four-inch screen. '
        'You will prototype flows, run usability testing on an actual warehouse floor, and '
        'extend the design systems patterns we use across the console and the device.'
        || E'\n\n' ||
        'We are looking for 5+ years of design experience on B2B SaaS products, strong Figma '
        'craft, and comfort with customer research in a noisy environment. Cross-functional '
        'collaboration with operations is constant.' || E'\n\n' ||
        'Hybrid in Seattle, two days a week in the office, plus a site visit most months.',
        155000.00, 185000.00, 'USD', 'YEAR'
    ),
    (
        'lv-clearwatersystems-6684', 'lever:clearwatersystems', '6684',
        'Clearwater Systems', 'Product Designer',
        'Salt Lake City, UT, United States', 'On-site', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Utah","city":"Salt Lake City"}]'::jsonb,
        date_trunc('second', now() - interval '10 days'), 'DATE',
        'https://jobs.clearwatersystems.example/openings/6684',
        'Clearwater Systems builds billing and metering software for rural water districts. It '
        'is not glamorous work, and a billing error in a town of four thousand people is a very '
        'concrete problem for the person who gets the bill.' || E'\n\n' ||
        'You will design the customer-facing side: the account portal, the bill itself, the '
        'payment plan flow and the leak alert. Expect wireframing, prototyping in Figma, and '
        'usability testing with customers across a wide range of comfort with computers. Our '
        'design systems library covers the basics and you will push it further.' || E'\n\n' ||
        'Requirements: 2+ years of product design experience, Figma fluency, and a serious '
        'approach to accessibility — plain language and a bill a person can actually read are '
        'the measure of success here.' || E'\n\n' ||
        'On-site in Salt Lake City. We are unable to provide visa sponsorship for this role.',
        110000.00, 132000.00, 'USD', 'YEAR'
    ),
    (
        'gh-brightkiln-3312', 'greenhouse:brightkiln', '3312',
        'Brightkiln', 'Staff Designer',
        'Remote — anywhere', 'Remote', false,
        NULL, ARRAY[]::text[],
        '[]'::jsonb,
        date_trunc('second', now() - interval '5 days 7 hours'), 'TIMESTAMP',
        'https://jobs.brightkiln.example/roles/3312',
        'Brightkiln makes production planning software for small-batch manufacturers — '
        'ceramics studios, furniture shops, specialty food. We are forty people in eleven '
        'countries and we have never had an office.' || E'\n\n' ||
        'This staff role owns the planning model: capacity, batches, lead times, and the hard '
        'question of what a studio should make next. It is the most conceptually difficult area '
        'in the product and it has defeated two previous attempts. You will do deep user '
        'research with studio owners, model the domain, prototype aggressively, and then do the '
        'interaction design to make a scheduling engine legible to someone who went to art '
        'school.' || E'\n\n' ||
        'We want 8+ years of product design experience, at least some with genuinely complex '
        'systems, excellent written communication for an asynchronous team, and the judgement '
        'to simplify a model rather than add a setting. Experience with design systems and with '
        'experimentation both help.' || E'\n\n' ||
        'Remote from anywhere. We pay a single global band in USD and hire through an employer '
        'of record.',
        NULL, NULL, NULL, NULL
    ),
    (
        'as-ravenline-8807cd', 'ashby:ravenline', '8807cd',
        'Ravenline', 'Product Designer II',
        'Atlanta, GA, United States', 'Hybrid', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Georgia","city":"Atlanta"}]'::jsonb,
        date_trunc('second', now() - interval '7 days 3 hours'), 'TIMESTAMP',
        'https://jobs.ravenline.example/postings/8807cd',
        'Ravenline is a B2B SaaS company selling contract review tooling to in-house legal '
        'teams. Our users read for a living, which sets an unusually high bar for how we handle '
        'text on a screen.' || E'\n\n' ||
        'You will design the review experience: how a clause is flagged, how a comparison '
        'against the playbook is shown, and how a reviewer moves through two hundred pages '
        'without losing their place. Expect detailed interaction design, prototyping in Figma, '
        'and usability testing with lawyers who will tell you exactly what is wrong.'
        || E'\n\n' ||
        'We are looking for 3+ years of product design experience, strong Figma skills, and '
        'visual design judgement applied to typography and density rather than illustration. '
        'Comfort reading an A/B test result is useful; we run experimentation on most '
        'workflow changes.' || E'\n\n' ||
        'Hybrid in Atlanta, three days a week in our Old Fourth Ward office. Visa sponsorship '
        'is available.',
        122000.00, 145000.00, 'USD', 'YEAR'
    ),
    (
        'lv-orbitlabs-5577', 'lever:orbitlabs', '5577',
        'Orbit Labs', 'UX Designer',
        'Remote — United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":null,"city":null}]'::jsonb,
        date_trunc('second', now() - interval '2 days 14 hours'), 'TIMESTAMP',
        'https://jobs.orbitlabs.example/roles/5577',
        'Orbit Labs makes observability tooling for small engineering teams. This role is on '
        'the onboarding squad: the first twenty minutes of the product, from signing up to '
        'seeing your own traces.' || E'\n\n' ||
        'Onboarding is where we lose people, so the work is measured. You will map the current '
        'path, find where it breaks, and redesign it in pieces we can ship and measure — which '
        'means a lot of prototyping, a lot of A/B testing, and regular usability research with '
        'engineers trying the product cold.' || E'\n\n' ||
        'We are looking for 4+ years of design experience, Figma fluency, comfort with '
        'experimentation and with reading a funnel, and enough technical curiosity to install '
        'an agent yourself before you design the page that asks someone else to. Our design '
        'systems library is well maintained and you will work inside it.' || E'\n\n' ||
        'Remote within the United States, with quarterly weeks in Austin.',
        140000.00, 165000.00, 'USD', 'YEAR'
    ),
    (
        'gh-pinewood-4902', 'greenhouse:pinewood', '4902',
        'Pinewood', 'Design Lead',
        'Montreal, QC, Canada', 'Hybrid', true,
        'CA', ARRAY['CA'],
        '[{"country":"CA","region":"Quebec","city":"Montreal"}]'::jsonb,
        date_trunc('second', now() - interval '8 days'), 'DATE',
        'https://jobs.pinewood.example/careers/4902',
        'Pinewood builds permitting and inspection software for small municipalities. Our '
        'Canadian team serves Quebec and the Maritimes, and this role leads design for it.'
        || E'\n\n' ||
        'You will lead three designers and stay hands-on yourself. Half the job is craft — '
        'reviews, interaction design on the hardest flows, keeping our design systems aligned '
        'with the larger team — and half is people and planning: growth, hiring, and making the '
        'case for research time when a deadline is close. Bilingual product work means every '
        'layout has to survive a French string thirty percent longer than the English one.'
        || E'\n\n' ||
        'We are looking for 7+ years of product design experience with at least two leading '
        'designers, strong accessibility practice, and professional French and English. '
        'Government or civic product experience is welcome.' || E'\n\n' ||
        'Hybrid in Montreal, two days a week in the Mile End office.',
        145000.00, 175000.00, 'CAD', 'YEAR'
    ),
    (
        'as-lumenhealth-9915bf', 'ashby:lumenhealth', '9915bf',
        'Lumen Health', 'Design Systems Designer',
        'Phoenix, AZ, United States', 'Remote', false,
        'US', ARRAY['US'],
        '[{"country":"US","region":"Arizona","city":"Phoenix"}]'::jsonb,
        date_trunc('second', now() - interval '9 days 11 hours'), 'TIMESTAMP',
        'https://jobs.lumenhealth.example/roles/9915bf',
        'Lumen Health builds the scheduling and records tools community clinics run on. Four '
        'product squads now ship into the same application and the seams are starting to show.'
        || E'\n\n' ||
        'This role owns our design system end to end: components, tokens, documentation, and '
        'the migration plan that gets four hundred existing screens onto it. You will pair with '
        'front-end engineers on implementation, define the accessibility requirements every '
        'component has to meet, and keep the Figma libraries and the code in step.'
        || E'\n\n' ||
        'We are looking for 6+ years of design experience with substantial design systems '
        'ownership, deep Figma library skills, enough front-end literacy to review a pull '
        'request, and the patience for the long unglamorous middle of a migration. Healthcare '
        'experience is not required; care about the people using these tools at 7am is.'
        || E'\n\n' ||
        'Fully remote in the United States. Visa sponsorship is available for this role.',
        158000.00, 182000.00, 'USD', 'YEAR'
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
