# SeekFolio — Job Ingestion Service (Design)

**Date:** 2026-12-19
**Status:** Awaiting review
**Slice:** 1 of N — first step toward an enterprise-grade SeekFolio

---

## 1. Context and intent

SeekFolio today is a browser-only prototype: 2,225 lines of vanilla HTML/CSS/JS
with no backend, no accounts, no database and no tests. All state lives in a
single `localStorage` key (`seekfolio-prototype-v2`). Every page load fans out
from the user's browser to 22 company job boards (Greenhouse, Ashby, Lever) and
holds the results in memory until refresh.

The owner intends to operate SeekFolio as **a real product with real users**.
That makes the browser-side fan-out untenable on three counts: it multiplies
outbound load on third-party boards by the user count, it loses every tracked
application when browser data is cleared, and it cannot serve two devices.

**Hard constraint carried into this design:** the frontend UI and UX must not
change. Markup, CSS, design tokens, layout, copy, animation and interaction flow
stay exactly as they are. The visible design is a finished deliverable, built
from the "SeekFolio UI" Figma file and backing a UX portfolio case study with
already-recorded walkthrough videos. Every decision below is constrained to
produce zero visual change.

**Budget constraint:** the owner is not willing to spend thousands. Target
operating cost at launch is roughly $30/month of infrastructure and $0 of data
licensing.

### Success criteria

1. `live.js` makes one API call instead of 22, and the rendered output is
   indistinguishable from today's.
2. Outbound requests to third-party job boards fall by roughly three orders of
   magnitude per user.
3. Job data survives a browser-data clear and a server restart.
4. The normalizer's parsing rules — currently untested regexes — are covered by
   tests, including a parity test against the existing JS behaviour.
5. No pixel of the UI changes.

### Non-goals for this slice

Named explicitly so they do not creep in:

- Accounts, identity, authentication.
- Migrating application-tracking state (`S`) off `localStorage`.
- Server-side fit matching. `fitFor()`, `skillsIn()` and `matchesTitle()` stay
  in the browser for now.
- Document generation (resume/cover letter).
- Billing, plans and entitlements.
- Outreach and messaging.
- **Enabling** verified-email lookup. The Hunter proxy is ported in this slice
  but ships disabled by configuration — see §5.5.
- Adding new job sources for breadth. See §4.3 for why this is blocked until
  slice 2.

---

## 2. Decisions already taken

| Decision | Choice | Rationale |
|---|---|---|
| Backend language | **Java** | Owner directive. Costs nothing to adopt: there is no backend to port. `server.py` is ~150 lines of static file server plus two proxy endpoints. |
| Framework / store | **Spring Boot 3.x, PostgreSQL, Flyway** | Matches the owner's existing Java/Spring tooling. Versions pinned at implementation time rather than guessed here. |
| Java version | **21 LTS** | Widely supported; Spring Boot 3.x requires 17+. |
| Architecture | **Modular monolith** | One deployable, one database, enforced internal module boundaries. Microservices would add distributed debugging and several times the hosting cost for scale that does not yet exist. Boundaries are drawn so `ingest` can be lifted out first if load ever demands it. |
| Contact data | **Hunter is kept, ported to Java, and shipped disabled.** It becomes a paid-plan feature. | Hunter is cheap (~$34–150/mo), is a French company directly subject to GDPR, publishes a DPA, and handles data-subject requests. The existing proxy already filters to `verification.status == "valid"` and `type == "personal"` and surfaces confidence plus source links — a defensible setup. Cognism/ZoomInfo were rejected on cost (§2 budget). Crucially, the vendor does not create the obligation: as controller, SeekFolio owes Article 14 notice, a legitimate-interest assessment and deletion/objection handling regardless of whose API it calls. The spend goes on that compliance work rather than on a pricier vendor. |
| Contact-data gating | **Verified-email lookup is entitlement-gated: Hunter credits are spent only for paying customers** | Owner directive. Hunter bills per search, so gating the feature behind a paid plan means the cost only ever appears alongside revenue. See §5.5 — this creates a dependency on identity and billing, which land in later slices. |
| Job data sourcing | **Keep current ATS board endpoints for slice 1; add free partner/affiliate feeds in slice 2** | Licensed aggregator feeds are out on budget. Free legitimate options exist (Adzuna, Careerjet, Jooble under partner/affiliate terms; USAJobs; Remotive, Arbeitnow, Himalayas, RemoteOK with attribution), because job boards' business model is traffic acquisition. Critically, the dominant risk reduction comes from *how* we fetch, not *which* endpoints — see §5.4. |
| Repository location | **Move out of `~/Downloads`** | Downloads is cleared, synced oddly, and is treated as untrusted content. Target `~/code/seekfolio`. Approved by owner. |

### Known accepted risk

The Greenhouse, Ashby and Lever board endpoints are **public but not licensed**.
They exist to power each employer's own careers page; systematically aggregating
them into a commercial product is plausibly outside their terms. Moving to a
single polite cached server-side crawl (§5.4) reduces the practical risk
enormously but does not resolve the terms question. This is recorded as an
accepted, known risk, to be retired in slice 2 by shifting breadth onto
partner/affiliate feeds with written terms.

---

## 3. Architecture

Monorepo. The frontend directory is not restructured.

```
seekfolio/
├── seekfolio-site/              # unchanged (see §4 for the only edit)
├── seekfolio-prototype/         # legacy prototype, left in place
├── seekfolio-api/               # new Spring Boot application
│   └── src/main/java/design/seekfolio/
│       ├── ingest/              # source adapters, scheduler, normalizer, dedupe
│       ├── jobs/                # persistence + read API
│       └── shared/
└── docs/superpowers/specs/
```

### Module boundaries

- `jobs` owns the `Job` aggregate, its persistence and the read API. It exposes
  a repository port and knows nothing about sources.
- `ingest` depends on `jobs` **one way only**, writing through that port. It
  never touches `jobs` internals.
- `shared` holds cross-cutting primitives only. No business logic.

This one-way dependency is what makes `ingest` extractable into its own service
later without rework. Boundary violations should be enforced mechanically
(ArchUnit or Spring Modulith), not by convention.

### Foundations (prerequisite to all feature work)

Nothing in the list below currently exists:

1. `git init`, **local only**. No remote, nothing pushed. Owner directive: the
   repository stays on the laptop. `.gitignore` covers build output and —
   critically — any `.env`. The existing `HUNTER_API_KEY` lives in
   `SeekFolio/.env` and must never be committed.
2. Maven build. (Either build tool works for a single application module;
   Maven is chosen to remove the ambiguity.)
3. **Local verification instead of hosted CI.** Because nothing is pushed,
   GitHub Actions does not apply. Build and tests run via a `pre-commit` git
   hook and a single `make verify`-style entry point. If a remote is ever
   added, the same command becomes the CI step unchanged.
4. Testcontainers for PostgreSQL in integration tests (requires a local
   container runtime — Docker Desktop, Colima or Podman).

---

## 4. The frontend contract

This section is the guard on the no-UI-change constraint.

### 4.1 Response shape

Dictated by `base()` at `live.js:57` and consumed throughout `app.js`. The API
emits it verbatim:

```json
GET /api/jobs
{
  "fetchedAt": "2026-12-19T22:14:03Z",
  "failedSources": ["Lyft"],
  "jobs": [
    {
      "id": "gh-figma-4512003",
      "company": "Figma",
      "title": "Product Designer",
      "location": "San Francisco, CA",
      "workplace": "Hybrid",
      "foreign": false,
      "posted": "2026-12-18T09:00:00Z",
      "postedPrecision": "TIMESTAMP",
      "url": "https://boards.greenhouse.io/figma/jobs/4512003",
      "text": "…plain text description…",
      "salary": { "min": 150000, "max": 190000 },
      "pay": { "min": 150000, "max": 190000, "currency": "USD", "period": "YEAR" }
    }
  ]
}
```

`salary` is `null` when the posting does not state a yearly USD range. `url` is
empty when the source gave anything other than an `https://` URL.

**Pay in the API.** The API gains an additive field
`pay: { min, max, currency, period }` (`period` is `HOUR`, `DAY`, `WEEK`, `MONTH`,
`YEAR` or `UNSPECIFIED`, which means the posting named no period for a currency without tuned bounds and none is claimed; amounts may carry cents; any ISO 4217 currency the posting states, shown as stated and never converted; in free text the parser recognises a curated list of active codes and unambiguous signs, and prefers no pay to a guess).
The legacy `salary { min, max }` the current frontend reads is filled **only for
USD + YEAR**, because `live.js` `money()` renders every salary as
`"$" + Math.round(n/1000) + "k"` and would otherwise show wrong pay (an hourly or
rupee figure as thousands of dollars). The visible rendering change ships in
Task 11, and only after the owner approves the exact strings. There is no FX
conversion: pay is shown in the currency the posting stated.

### 4.2 The only frontend edit

`live.js` loses the `SOURCES` object and the `Promise.allSettled` fan-out in
`load()`. `load()` becomes a single fetch. Everything else in `live.js` —
`fitFor`, `skillsIn`, `matchesTitle`, every view function, every action — is
untouched, as is every other file.

Existing UI states are fed by the new fields with no new states added:

| UI element | Fed by |
|---|---|
| "Fetched at 3:42 PM" (`live.js:239`) | `fetchedAt` |
| "Couldn't load: X." banner (`live.js:240`) | `failedSources` |
| "Couldn't load live jobs" panel (`live.js:230`) | empty `jobs` array, which already sets `L.status = "error"` |

### 4.3 Why breadth is blocked until slice 2

The response must carry full `text`, because `fitFor()` regexes the description
for years-of-experience, named skills and sponsorship language, and `detailView`
renders it. A few hundred design postings is an acceptable payload. Aggregator-
scale breadth is not.

The sequencing is therefore forced: **slice 2 is server-side fit matching**, and
the free partner/affiliate feeds ship with it. Adding sources before matching
moves would blow up the payload. This is a deliberate ordering, not an oversight.

### 4.4 CSP improvement

Once jobs are served from SeekFolio's own origin, `_headers` can drop
`boards-api.greenhouse.io`, `api.ashbyhq.com` and `api.lever.co` from
`connect-src`, leaving `'self'`. The API must therefore be served **same-origin
behind a reverse proxy**, not on a separate origin. This strictly tightens the
existing policy and changes nothing visual.

---

## 5. Data flow

```
 Scheduler (every 30 min, staggered per source)
      │
      ▼
 SourceAdapter.fetch()                     one per source, isolated failure
   Greenhouse · Ashby · Lever                 (direct port of live.js SOURCES)
      │
      ▼
 Normalizer            RawPosting → Job
   html→text · salary extraction · US/abroad · https-only url · posted precision
      │
      ▼
 Dedupe            upsert on (source, source_job_id)
      │            then cross-source match on normalized (company, title, location)
      ▼
 PostgreSQL        content_hash skips no-op writes; last_seen_at bumped per crawl
      │
      ▼
 Closure sweep     absent from 3 consecutive crawls → closed_at set
      │
      ▼
 GET /api/jobs     served from DB, cached, one fast response
```

### 5.1 Source adapters

One class per source behind a common interface. Each returns `RawPosting`
objects and is responsible only for talking to its source. Parsing logic is a
direct port of the corresponding function in `live.js:SOURCES`, including its
discipline of treating all posting content as untrusted text.

Greenhouse's list→detail N+1 is forced by their API. Server-side it is mitigated
by only fetching detail for postings that are new or whose `source_updated_at`
— the source's own last-modified stamp, read from the list response — is newer
than the stored one. Steady-state crawls then cost one list request per board.

**This gate cannot be `content_hash`.** An earlier draft of this section said it
was, which is circular and unimplementable: `content_hash` covers
`description_text`, and `description_text` exists only in the *detail*
response, so computing the hash would require the very fetch the hash was meant
to skip. The two columns do different jobs — `source_updated_at` decides
whether to **fetch**, `content_hash` decides whether to **write**.

Greenhouse already supplies `updated_at` in its list payload (`live.js:83`
reads it today as a fallback for `posted`), so the gate needs no extra request.
Where a source supplies no such stamp, `source_updated_at` is null and that
source degrades to fetching detail every crawl — correct, just not cheap.

### 5.2 Schema

`job` table, natural key `(source, source_job_id)` unique:

| Column | Notes |
|---|---|
| `id` | PK — the site's own `gh-`/`as-`/`lv-` identifier, **not** a generated surrogate; see below |
| `source`, `source_job_id` | unique together |
| `company`, `title`, `location`, `workplace` | normalized text |
| `foreign_only` | boolean; role listed only outside the US |
| `posted_at` | timestamp |
| `posted_precision` | `DATE` or `TIMESTAMP` — see below |
| `url` | https only, else empty |
| `description_text` | plain text, HTML stripped |
| `salary_min`, `salary_max`, `salary_currency`, `salary_period` | nullable, all four null together; currency any ISO 4217 code (`^[A-Z]{3}$`), shown as stated, never converted; amounts `numeric(14,2)`, period `HOUR`/`DAY`/`WEEK`/`MONTH`/`YEAR`/`UNSPECIFIED` |
| `source_updated_at` | nullable; the source's own last-modified stamp, gates the detail fetch (§5.1) |
| `content_hash` | skips no-op writes |
| `first_seen_at`, `last_seen_at`, `closed_at` | lifecycle |

**`id` is data, not a surrogate.** An earlier draft of this table called it a
surrogate PK. It cannot be one: `id` is the exact string `live.js` produces
today, and users' `localStorage` (`S.liveSaved`, `S.jobState`, `S.opened`,
`S.apps`) is keyed on it, so it must stay byte-identical or every existing
user's saved jobs and application history silently detach. Ingestion supplies
it; the database never generates it. A surrogate would not replace this column,
only add a join beside it — and later tables reference the same identifier the
frontend already holds.

**`posted_precision` is not optional.** Some sources give a date with no time.
`recent()` at `live.js:313` already handles this correctly — date-only postings
are excluded from the 24-hour "Popping up now" window, because there is no hour
to show. Losing that distinction would make the 24-hour bubble row display
postings it cannot actually time, i.e. lie to the user. The column preserves the
existing honesty.

### 5.3 Dedupe — stated limitation

Within a source, `(source, source_job_id)` is exact and reliable.

Across sources it is not. The same role from Greenhouse and from an aggregator
shares no identifier. The approach here is normalized `(company, title,
location)` matching, which catches most duplicates and **will produce false
negatives**. This is shipped deliberately as a good-enough first pass, measured
in production, and improved as its own later slice. It is not presented as
solved.

### 5.4 Politeness as a requirement

This is the single largest risk reduction in the slice and is a hard
requirement, not a TODO:

- Per-source rate limiting.
- A real, identifying `User-Agent` with contact information.
- `robots.txt` respected.
- Exponential backoff on 429 and 5xx.
- A per-source circuit breaker, so one dead board cannot slow the crawl.

Together these take the ATS board endpoints from a traffic pattern that gets an
IP blocked and a letter sent, to one nobody notices.

### 5.5 Verified emails — ported, disabled, entitlement-gated

The `GET /api/hunter` endpoint in `server.py` is ported to Java in this slice,
keeping its existing guarantees: the API key never reaches the browser, only
domains on the allow-list can be looked up, and only addresses Hunter marks
`valid` and `personal` are returned, with confidence and source links.

**It ships disabled by configuration.** The feature cannot be entitlement-gated
until identity and billing exist (slices 3 and 4), and shipping it ungated would
spend Hunter credits on anyone who visits, including scrapers.

No UI work is required for the disabled state, because it already exists:
`PROBLEMS.no_server` at `live.js:152` renders *"Email lookups are switched off in
this public demo"*, and the current site build already hardcodes that path.
`PROBLEMS.quota` likewise already covers a paid plan exhausting its credits.

When billing lands, enabling it requires: an entitlement check before any Hunter
call, per-user credit accounting, and a quota response mapped onto the existing
`quota` state.

#### Caching versus data minimisation — a deliberate trade

The largest cost lever is caching: one search for `figma.com` can serve every
user who opens a Figma job. But results are currently **never persisted** by
design — `live.js:150` states "real people's emails are never saved in the
browser," and `server.py` holds them in a process-memory dict that dies on
restart.

Persisting them server-side to conserve credits trades directly against data
minimisation. The resolution adopted here:

- Cache Hunter results in PostgreSQL with a **30-day TTL**, after which rows are
  deleted, not merely marked stale.
- A documented retention rule, and a deletion path that honours an objection or
  erasure request from the *data subject* (the contact), not only from the user.
- Cached contact data is never included in exports or logs.

This captures nearly all the credit saving while remaining defensible. It is a
conscious reversal of the prototype's never-persist stance and is recorded as
such rather than slipped in.

#### Compliance work this feature requires

Owed by SeekFolio as controller, independent of vendor. Mostly one-time:

1. A documented legitimate-interest assessment.
2. An Article 14 notice page (data obtained other than from the data subject).
3. A deletion/objection endpoint and a process behind it.
4. The retention rule above.
5. One external legal review before the feature is switched on.

### 5.6 Abuse protection

The new API is a normalized, deduped, unauthenticated job feed — valuable to
someone else's aggregator. Because there are no accounts in this slice, it needs
from day one:

- Per-IP rate limiting.
- A non-wildcard CORS policy naming only SeekFolio's own origin.

---

## 6. Error handling

- **An upstream failure never becomes a 5xx.** A failed source is reported in
  `failedSources`; every other source serves normally.
- **Stale beats absent.** If every crawl has failed for hours, serve the last
  good snapshot with its true `fetchedAt` and let the UI display the age. The
  existing "Fetched at …" line makes staleness visible without a new UI state.
- **Total emptiness** returns `200` with an empty `jobs` array, which already
  drives the existing error panel.
- Per-source circuit breakers prevent a dead board from degrading crawl latency.

---

## 7. Testing

The codebase currently has no tests at all.

| Layer | Scope |
|---|---|
| **Unit** | Normalizer pure functions: salary extraction, US/abroad classification, posted-precision, HTML→text, dedupe key construction. These regexes are load-bearing and have never been tested. |
| **Adapter** | Recorded JSON fixtures per source via WireMock. Parsing verified with no network access. |
| **Integration** | Testcontainers PostgreSQL. Full crawl → store → closure sweep → serve. |
| **Contract** | Asserts the `/api/jobs` response matches the shape `live.js` consumes, field for field. This is the automated guard on the no-UI-change constraint. |
| **Parity** | Identical fixtures fed to the existing JS normalizer and the new Java normalizer; outputs asserted equal. Proves the move preserves behaviour rather than asserting it. |

The parity test is the decisive safety net for the UI constraint and should be
written before the Java normalizer, not after.

---

## 8. Operating cost

| Item | Estimate |
|---|---|
| Compute (small instance: Hetzner / Fly / Railway) | $5–40/mo |
| PostgreSQL (Neon / Supabase; free tiers are real) | $0–25/mo |
| TLS; CI runs locally, so no hosted CI cost | $0 |
| Job data | $0 |
| Hunter (not incurred in this slice — feature ships disabled) | $0 now, ~$34–150/mo once enabled |
| **Total for slice 1** | **~$30/mo** |

Spend scales with users, by which point there is revenue. Hunter is the one
usage-priced dependency, and by design it is never charged except against a
paying customer (§5.5).

> **This table costs a non-AWS deployment and is superseded for production.**
> It was written before the owner confirmed that production runs on AWS. The
> compute and database rows above (Hetzner/Fly/Railway, Neon/Supabase) describe
> an architecture this project is no longer targeting. **See §8a for the AWS
> topology and its cost shape.** The table is kept because it still bounds the
> *local development* cost, which is zero, and because the $0 job-data and
> Hunter rows hold regardless of host.

---

## 8a. AWS deployment (production)

Added 2026-12-19 on owner direction: production PostgreSQL runs on AWS, not a
laptop. This section records the target topology and what slice 1 must honour so
that moving there is configuration rather than rework. **No task in this slice
deploys anything** — deployment is its own later slice.

### What is already config rather than code

`application.yml` reads `SEEKFOLIO_DB_HOST/PORT/NAME/USER/PASSWORD` as
environment variables with local defaults, so repointing at RDS or Aurora needs
no code change. **This property is load-bearing and must be protected**: no task
may hard-code a database endpoint, and no task may read `.env` from application
code (only the Makefile does, for local development).

### Deployment model: one image, two entry points

**§8a assumes a single deployable artifact with two entry points, not two
services.** This is stated explicitly because §2, §3 and §5 describe an
in-process scheduler inside one Spring Boot application, and a naive reading of
the table below would contradict them.

The same image runs either as the web application (serving `/api/jobs`) or as a
one-shot crawl task, selected by a Spring profile or launch argument. EventBridge
Scheduler invokes the crawl entry point; the web entry point never schedules
anything in production. This keeps §2's "one deployable" decision intact while
allowing the two workloads to be priced and scaled separately, and it is why a
SnapStart Lambda web tier is viable — an in-process scheduler could not run
there.

Extracting `ingest` into a genuinely separate service remains what §2 permits
"if load ever demands it", and is not what this section proposes.

### What slice 1 must actually do, and what waits for deployment

Of the four items below, **only connection-pool sizing is actionable in slice 1**
— `application.yml` currently sets none. Database TLS, secrets from Secrets
Manager, and Flyway-as-a-deploy-step are all deployment-time concerns, recorded
here so they are designed for rather than discovered. Slice 1's obligation to
them is negative: do nothing that makes them harder.

### Four things to design for

| Item | Current state | Required for AWS |
|---|---|---|
| **TLS to the database** | JDBC URL has no `sslmode` | `sslmode=verify-full` with the RDS CA bundle in the truststore. Unencrypted database traffic inside a VPC is still a finding. |
| **Flyway at startup** | `spring.flyway.enabled: true`, migrates on boot | With more than one instance, every instance migrates on boot. Flyway takes a lock so it is mostly safe, but the correct pattern is migration as a separate deploy step. Keep migrations backward-compatible and non-destructive so either pattern works and a rolling deploy is safe. (Not "idempotent" — Flyway versioned migrations run exactly once by design.) |
| **Secrets** | `.env`, loaded by the Makefile | `.env` does not exist on AWS. Production reads Secrets Manager or SSM Parameter Store. The env-var indirection already makes this a swap. |
| **Connection pool** | Hikari default, 10 per instance | Multiplies by instance count against a fixed `max_connections`, and on Aurora Serverless v2 it also drives ACU. Pool size must be explicitly configured, not defaulted. |

### Cost model: usage-priced where it can be

SeekFolio divides into three workloads with genuinely different cost shapes,
which is what makes a mostly-usage-priced start possible:

| Workload | Shape | Usage-priced? |
|---|---|---|
| **Crawler** (every 30 min) | Scheduled batch, idle ~99% of the time | **Its own compute, yes** — EventBridge Scheduler → Fargate task or Lambda, pennies per month. **But see the caveat below: the crawl cadence, not the crawler, dominates database cost.** |
| **Read API** (`/api/jobs`) | Must answer immediately | **Partly.** A JVM on Lambda has poor cold starts; **SnapStart** mitigates this substantially and is the route if usage pricing matters more than tail latency. Otherwise one small always-on task. |
| **PostgreSQL** | Stateful | **Yes, now.** Aurora Serverless v2 supports a **0-ACU minimum with auto-pause**, so idle compute approaches zero (storage still bills). Cost: roughly 15 seconds to resume after a pause. |

**Correction to advice given in conversation, not to §8.** An earlier assessment
given to the owner verbally implied Aurora carried a ~$43/month idle floor from a
0.5-ACU minimum. That figure never appeared in §8 and is recorded here only
because the owner's budget decision was taken partly on it. The minimum no longer
applies — 0-ACU auto-pause removes it — so usage pricing is viable for all three
workloads, which it was not when that figure was quoted. All pricing in this spec
is directional and must be re-checked before anything is contracted.

**Relationship to §8.** §8's cost table prices a non-AWS deployment and is
superseded for production by this section; it now carries a pointer saying so.
The two are not reconciled into one table deliberately: §8 bounds local
development cost, §8a prices production, and collapsing them would obscure which
figure applies to which environment.

**How firm is "AWS"?** The owner's words were that PostgreSQL "would be in AWS",
given launch and the need to scale, and explicitly "not on this laptop". It is
not recorded whether AWS is a requirement or the assumed default. This matters,
because it decides whether the alternatives below are in scope at all:

- If **AWS is required**, Neon and Supabase are out of scope and the choice is
  Aurora Serverless v2 versus provisioned RDS.
- If the requirement is only **managed, hosted, scalable PostgreSQL**, then
  **Neon** and **Supabase** are worth weighing — both are real PostgreSQL with
  genuine free tiers that scale to zero, cheaper than Aurora at low traffic, at
  the cost of a third-party dependency rather than one AWS account.

**Answered (2026-12-20).** AWS is not required to start: launch scale is
~1,000 users/day, budget is tight, and the owner is fine with a cloud-hosted
managed Postgres (Neon or Supabase) rather than AWS. AWS remains the
anticipated path if/when traffic or scale require migrating later — this
section's topology is kept for that point, not discarded. Until that
migration, treat Neon/Supabase (real PostgreSQL, free tier scaling to zero)
as the selected database, and everything in §8a that assumes AWS-only
services (Secrets Manager, RDS/Aurora specifics) is deferred, not built.

**Aurora DSQL is deliberately excluded.** It is PostgreSQL-*compatible* rather
than PostgreSQL: no extensions, a reduced SQL surface, optimistic concurrency,
and Flyway support cannot be assumed. Not a fit for a schema this ordinary,
which needs none of its distributed guarantees.

### The caveat that undercuts "usage-priced throughout"

**A 30-minute crawl cadence largely defeats 0-ACU auto-pause.** Every crawl
writes to PostgreSQL, so every crawl wakes a paused database, which then stays
awake for the crawl plus the auto-pause delay before it can scale back down.
With a crawl every 30 minutes the database is therefore awake a substantial
fraction of each hour — not idle ~99% of the time like the crawler's own compute.

The practical consequences:

- The crawler's "pennies per month" prices only its own compute. The database
  cost it induces is larger and is not in that row.
- Conversely, readers of `/api/jobs` almost never meet a cold ~15 second resume,
  because the crawl keeps the database warm. The resume-latency objection to
  Aurora is weaker than it first appears; the cost saving is too.
- **A provisioned `db.t4g.micro` may be cheaper than Aurora Serverless v2 at
  this duty cycle.** That is an arithmetic question, not a judgement call, and it
  must be answered with current pricing before anything is contracted.

Levers, if usage pricing on the database matters: lengthen the crawl interval,
or batch crawls into fewer, larger runs (every 2–4 hours rather than every 30
minutes). Job postings do not change every half hour, so a longer interval costs
little product value — see §5 for the scheduler's configured cadence.

> **Unverified figure:** the auto-pause delay is believed to be on the order of
> five minutes minimum, but this was not checked against current AWS
> documentation. The conclusion above holds for any non-trivial delay; the exact
> duty-cycle percentage does not, and must be measured rather than assumed.

### Recommendation

Usage-priced for compute, **measured for the database**: scheduled crawler on
Fargate or Lambda, and the API on either SnapStart Lambda or one small always-on
task depending on how much resume latency matters.

For the database, do the arithmetic described above before choosing between
Aurora Serverless v2 with auto-pause and a provisioned `db.t4g.micro`. Do not
assume serverless is cheaper here — the crawl cadence is what decides it.

### Conflict to resolve before deploying

This repository is **local-only by owner directive** — no remote, no push
(§3 Foundations item 1, and README section 6). Deploying to AWS requires the
code, or an image built from it, to leave the machine. An ECR image push is not
a git remote, so it may satisfy the directive's letter, but the directive must
still be explicitly relaxed rather than quietly reinterpreted. The deployment
slice (§9 item 9) must state which route is taken: a private git repository, or
image builds pushed to ECR with no source remote. Recorded here so the
contradiction is resolved deliberately rather than discovered mid-deploy.

---

## 9. Slices after this one

Each slice gets its own spec, plan and implementation cycle.

1. **Ingestion service** ← this spec
2. **Server-side fit matching** + free partner/affiliate feeds for breadth
   (blocked on each other per §4.3)
3. **Identity and persistence** — accounts; `S` moves from `localStorage` to a
   real schema. Multi-device, export, deletion.
4. **Billing and entitlements** — plans, payment, entitlement checks, credit
   accounting.
5. **Enable verified emails** — flip the §5.5 feature on behind the entitlement
   gate, with the compliance work and legal review done first.
6. **Documents** — resume and cover-letter generation server-side, with the
   "never invent anything" rule enforced and auditable.
7. **Outreach and messaging.**
8. **Observability, compliance, SRE.**
9. **AWS deployment** — the topology in §8a: image with two entry points,
   EventBridge-scheduled crawl, database choice settled by the arithmetic in
   §8a, secrets from Secrets Manager, Flyway as a deploy step. This slice is
   also where the local-only/no-push directive must be explicitly relaxed.

**Dependency note:** verified-email lookup (5) cannot ship before identity (3)
and billing (4), because the owner's requirement is that Hunter credits are
spent only for paying customers. This is why the feature is ported but disabled
in slice 1 rather than either dropped or switched on.

---

## 10. Product rules to preserve

These are currently enforced in code, not merely documented, and are the
product's distinguishing asset. They carry forward unchanged:

- SeekFolio never submits an application.
- Nothing untrue is added to a resume, cover letter or message.
- Unstated facts show as "not stated" rather than being guessed.
- Postings are untrusted text and are always escaped.
- Nothing is sent without an explicit user click.
