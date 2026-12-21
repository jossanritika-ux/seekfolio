# SeekFolio demand-driven crawl, board registry and emergency crawl — design

Status: written 2026-12-21, awaiting owner review. Follows the accounts slice
(`2026-12-20-seekfolio-accounts-design.md`) and extends the ingestion slice
(`2026-12-19-seekfolio-ingestion-design.md`).

## 1. Goal

Today the crawler reads a fixed list of 60 boards from `application.yml` on one fixed schedule,
whatever users want. The owner expects up to about 20,000 companies. This slice:

1. moves boards into a database **registry** with health, learned history and tiers;
2. crawls each board at a frequency that follows demand (hot, warm, cold);
3. runs a small **emergency crawl** for a user whose confirmed fit rules match fewer than 5 stored
   jobs, so they see relevant jobs quickly, then lets the normal crawl catch up;
4. discovers new boards from a seed list by **probing**.

## 2. Decisions (owner, 2026-12-21)

| Question | Decision |
| --- | --- |
| Emergency crawl trigger | Starts from the user's **fit rules**, as soon as they are saved and confirmed (including during onboarding), when fewer than **5** open stored jobs match their titles and places. Not at sign-up, not from unconfirmed defaults |
| Meanwhile | The user keeps seeing the jobs already stored, plus the bubble progress row |
| Which boards | **Learned from past crawls**: each board remembers the countries and job families it carried; the best matches for the user's titles and places, newest-checked first, about 20 to 30 boards |
| New boards | **Seed list plus automatic probing** (polite client, one request per provider per company). No probing without `LIVE_CRAWL=yes` |
| Progress look | The **login page's bubble look** (physics bubbles, company logos) **replaces the "Popping up now" sliding row** on the Today page |
| Samples | Real accounts **never see sample data**. A new account must finish onboarding (resume or typed experience, then confirm fit rules). No "Save and finish later" for new accounts. The dev sign-in user keeps the sample data |
| Live crawling | Never on the laptop unless the owner passes `LIVE_CRAWL=yes`. Tests use fixtures and WireMock only |

Standing constraints that still hold: same `PoliteHttpClient` limits (no bypass); an emergency fetch
must **not** count toward `ClosureSweep`'s "3 successful crawls" (upsert and `markSeen` only); an
emergency and a normal crawl never run on the same board at the same time.

Not in this slice: user-suggested companies, India-specific sources, a progress screen beyond the
bubble row, billing.

## 3. Board registry

Table `board`:

| Column | Meaning |
| --- | --- |
| `id`, `provider`, `token`, `workday_host`, `workday_tenant`, `workday_site`, `company`, `logo_domain` | What the crawler needs today (`Board` configuration) |
| `status` | `NEW`, `ACTIVE`, `PAUSED`, `DISABLED` (automatic after repeated failures), `DO_NOT_COLLECT` (employer takedown) |
| `tier` | `HOT`, `WARM`, `COLD` |
| `last_crawled_at`, `last_success_at`, `consecutive_failures` | Health; a dead board stops being hammered |
| `open_jobs`, `countries`, `families` | Learned from the last crawl, used to choose boards for a user |
| `avg_list_bytes`, `size_cap_bytes` | Adaptive response cap learned from observed size, with a hard ceiling (the global 32 MB / 2 MB caps stay) |
| `discovered_by` | `SEED`, `PROBE` |

- Migration moves the 60 configured boards into the table (idempotent seed from the YAML on first
  start; the YAML list is then only a seed source).
- **Tiers.** HOT: boards that matched any user's fit rules in the last 14 days, due every 6 hours.
  WARM: active boards with open jobs in an enabled family, due every 24 hours. COLD: everything
  else and new boards after the first crawl, due every 7 days. A normal crawl run takes the boards
  that are due, within a run budget; the 6-hourly external schedule is unchanged.
- **Failures.** After N (default 5) consecutive failed crawls a board becomes `DISABLED`; an owner
  command re-enables it. `DO_NOT_COLLECT` is never crawled and never re-added by probing.
- The host allow-list of `PoliteHttpClient` is built from active boards in the registry.

## 4. Emergency crawl

### Trigger
After fit rules are saved with `confirmed = true`, the server derives the user's **titles and places**
and counts open stored jobs matching them using the same matcher as alerts (`AlertMatcher`), so there
is one definition of "match". Fewer than `seekfolio.crawl.emergency.min-matches` (default 5) queues a
request. Changing an unrelated rule (salary, level) never starts one: requests are de-duplicated by a
fingerprint of titles plus places. One open request per user; a daily cap per user; a global hourly
cap on emergency boards fetched.

### Queue and worker
`crawl_request` (`user_id`, `titles`, `places`, `fingerprint`, `status`, `boards_planned`,
`boards_done`, `jobs_added`, timestamps) and `crawl_request_board` (one row per picked board with its
result). The tables belong to `ingest`; `accounts` reaches them only through the `shared.CrawlRequests`
interface (enqueue, read status). **The crawler is a separate process from the API**: the serving API
never fetches a job board. A new mode `SEEKFOLIO_MODE=crawl-worker` (no web server) runs a single worker
that polls for `QUEUED` requests and takes them one at a time. For each
picked board it takes the per-board lock (skipping a locked board or one crawled within the last
hour), fetches with the polite client, upserts and marks seen, and records the result. It never runs
the closure sweep. The worker runs only in `crawl-worker` mode, never in `serve` or one-shot `crawl` mode. In production the API's database user can read job tables and write only account and queue tables; the crawler's user writes job tables.

### Choosing boards
Score `ACTIVE` boards by overlap of learned `families` and `countries` with the user's titles and
places, weighted by `open_jobs`; take the top 20 to 30 (configurable), newest-checked first; give
`NEW` boards a small share so they learn their history.

### API
`GET /api/me/crawl-status` (signed in): the open request's status, boards finished so far (company,
logo domain, jobs found). Polled every few seconds by the bubble row. No endpoint lets a user pick
boards or trigger a crawl directly. Anonymous: 401. A user can read only their own request.

## 5. Probing and seed import

`make import-boards FILE=...` loads a seed list (company name, optional tokens). A probe job tests each
company against Greenhouse, Ashby, Lever and Workday patterns through the polite client (one request
each, small size cap, robots honoured), inserts hits as `NEW`, and records misses so they are not
retried for 30 days. Both commands refuse without `LIVE_CRAWL=yes`. Probing never contacts a host that
is not an allow-listed provider host.

## 6. Frontend (visible changes, owner-approved 2026-12-21)

1. Fit rules sync to the server (`PUT /api/me/state/fit-rules`) whenever a signed-in user changes
   them and when onboarding finishes, with a `confirmed` flag. Unconfirmed browser defaults never sync.
2. **Required onboarding** for an account with no confirmed fit rules; "Save and finish later" is
   hidden for it. Returning users edit rules from their profile as today.
3. **No sample data for real accounts** (sample person, applications, stats); honest empty states
   (wording table below). The dev sign-in user keeps the samples.
4. The **bubble row** (login page look) **replaces the "Popping up now" sliding row** on the Today page
   (owner, 2026-12-21). It shows company-logo bubbles for the newest matching jobs, and while a crawl
   request runs it also adds a bubble per company as its board finishes ("finding jobs for you").
   With reduced motion it falls back to a static row of the same logos. Same place, same height, no
   other screen changes.

### Empty-state wording (decided by the assistant, owner delegated 2026-12-21)

| Where | Text for a real account with no data |
| --- | --- |
| Today greeting | "Good morning" (no name; the avatar shows the first letter of the email) |
| Today, "Needs you" | "Nothing needs you yet. Applications you track will show up here." |
| Today, "This week" | 0 replies, 0 interviews, 0 applied, and "Your week fills in as you track applications." |
| Today, "Working for you" | "Nothing running yet. When you save a job or turn on alerts, you will see it here." |
| Applied | "No applications yet. Open a job and mark it applied to track it here." |
| Messages and outreach | "No messages yet." |
| Saved jobs | "No saved jobs yet. Save a job to find it here later." |
| Resume versions | "No resume yet. Add one in Profile." |

## 7. Security and privacy

- Titles and places are personal-ish preferences: never logged; the log holds counts and ids only.
  `crawl_request` rows are deleted after 30 days and cascade with the user.
- Same SSRF rules: every URL built from registry configuration plus validated ids; the registry is
  never writable from the API.
- Rate limits on the status endpoint; a request cannot be created by a client except through a
  fit-rules save.
- The privacy policy and retention schedule are updated in the same change (a new data item).

## 8. Testing

Trigger rules (under 5, 5 or more, unconfirmed, unrelated change, cap, dedupe); worker against
WireMock boards (board choice, locks, polite limits, never touches closure counts, failure handling);
registry migration from the YAML list; tier selection; probing with fakes; cross-user isolation; log
hygiene; ArchUnit (`ingest` publishes through `shared`, `accounts` owns requests and calls ingest
only through an interface in `shared`); jsdom tests for sync, required onboarding, empty states and the
bubble row. No test touches the live network.

## 9. Build order

1. Board registry, migration of the 60 boards, tiers, learned history.
2. Fit-rules sync, required onboarding, no samples for real accounts, empty states.
3. Request queue, worker, status endpoint.
4. The bubble row.
5. Seed import and probing (the only part that reaches live networks, last).
6. Docs: README, privacy policy and retention schedule updates.

## 10. Risks and open items

- **Cold start** stays real: a user whose titles and places no board has ever carried gets few jobs
  until probing finds boards that fit them.
- **Politeness at scale:** 20,000 boards is only feasible because most are cold; the per-host rate
  limits stay the ceiling.
- **Open:** the seed list content; whether `HOT` should also include boards users saved jobs from.
