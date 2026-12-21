# Demand-driven crawl, board registry and emergency crawl Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move boards into a database registry with tiers, and run a small emergency crawl, driven by a user's confirmed fit rules, when fewer than 5 stored jobs match.

**Architecture:** `ingest` owns the `board` registry, tier selection and the board-picking crawl (`EmergencyFetcher`, exposed to others only through an interface in `shared`). `ingest` also owns the `crawl_request` queue and a worker that runs only in a separate `SEEKFOLIO_MODE=crawl-worker` process; `accounts` enqueues requests and reads status only through `shared.CrawlRequests`. The serving API never fetches a job board. The frontend syncs fit rules, forces onboarding for new accounts, drops sample data for real accounts and replaces the "Popping up now" row with a bubble row.

**Tech Stack:** Java 21, Spring Boot 3.5.16, PostgreSQL/Flyway (next migration V10), Testcontainers, WireMock, vanilla JS with jsdom tests.

**Spec:** `docs/superpowers/specs/2026-12-21-demand-driven-crawl-design.md`

## Global Constraints

- Never run a live crawl or probe: tests use fixtures, WireMock (bound to `127.0.0.1`) and Testcontainers only. `make import-boards` and `make probe-boards` refuse without `LIVE_CRAWL=yes`.
- Same `PoliteHttpClient` for every request; adapters reach the network only through it; URLs are built from registry configuration plus validated ids (`^[A-Za-z0-9_-]{1,64}$`), never from payload.
- An emergency fetch is **upsert and `markSeen` only**: no `ClosureSweep`, no `crawl_board_success` row, no counting toward "3 successful crawls".
- Emergency and normal crawl never run on the same board at once (per-board PostgreSQL advisory lock).
- ArchUnit: `ingest -> jobs` one way; `jobs`, `ingest`, `contacts` never depend on `accounts`; `accounts` reaches ingest only via `shared` interfaces.
- Logs never hold titles, places, emails, tokens or session ids: counts and ids only. Named SQL, parameterised only (`SqlConstructionTest`).
- No visual change beyond the owner-approved ones in spec section 6. Never touch `hero-*`, `portal-*`, `bubbles-*`, `walk-*` files or `assets/hero-*`; reuse the physics engine by import.
- CSP unchanged. Commit trailer: `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Add files to git by name; never force-add `.superpowers`.

## Review Focus

- A fit-rules save that changes only salary or level must not start a crawl (fingerprint = titles + places only).
- Unconfirmed browser defaults must never queue a crawl or sync as the user's real rules.
- A board that is locked, crawled in the last hour, `DISABLED` or `DO_NOT_COLLECT` is never fetched by the emergency worker.
- A board that fails or is fetched partially (emergency) must not make its jobs look closed.
- A user must never read another user's request or board results; anonymous gets 401.
- Fit rules whose JSON shape the server cannot read must fail loudly (test), not silently never fire.

---

### Task 1: Board registry (V10) and migration of the 60 boards

**Files:**
- Create: `db/migration/V10__board_registry.sql`; `ingest/BoardRegistry.java`, `ingest/JdbcBoardRegistry.java`, `ingest/BoardSeeder.java`
- Modify: `ingest/CrawlService.java`, `ingest/DefaultPoliteHttpClient.java` (allow-list from registry), `ingest/IngestConfiguration.java` (`BoardCount`), `application.yml` (boards stay as the seed source)
- Test: `JdbcBoardRegistryIT`, `BoardSeederIT`, `BoardConfigurationTest` (adjusted)

**Interfaces:**
- Produces: table `board(id uuid pk, provider, token, workday_host, workday_tenant, workday_site, company, logo_domain, status, tier, last_crawled_at, last_success_at, consecutive_failures int, open_jobs int, countries text[], families text[], avg_list_bytes bigint, size_cap_bytes bigint, last_demanded_at, discovered_by, created_at, unique(provider, token))`; `interface BoardRegistry { List<Board> activeBoards(); Optional<Board> find(String provider, String token); void upsertNew(Board board, String discoveredBy); }` where `Board` keeps its current fields.
- `BoardSeeder`: on start, inserts every configured YAML board not yet in the table (idempotent); status `ACTIVE`, tier `WARM`, `discovered_by=SEED`.

- [ ] **Step 1:** `BoardSeederIT`: first start inserts 60 rows; second start inserts none; a row set `DISABLED` or `DO_NOT_COLLECT` is not reset by the seeder; the allow-list built from `activeBoards()` equals the allow-list built from YAML for the seeded set (and excludes `DISABLED`).
- [ ] **Step 2:** Implement migration, registry and seeder; `CrawlService` and the allow-list read `BoardRegistry.activeBoards()`; `application.yml` boards remain.
- [ ] **Step 3:** `make check` and `make verify` green; commit.

### Task 2: Tiers, due selection and learned history

**Files:**
- Create: `ingest/BoardScheduler.java` (`List<Board> dueBoards(Instant now, int budget)`), `ingest/BoardHistory.java`
- Modify: `ingest/CrawlService.java` (crawl due boards; record outcome), `ingest/BoardRegistry.java`, `ingest/JdbcBoardRegistry.java`, `IngestProperties.java` (`tiers.{hot,warm,cold}` intervals PT6H/PT24H/P7D, `maxConsecutiveFailures` 5, `runBudget`)
- Test: `BoardSchedulerTest`, `BoardHistoryIT`, `CrawlServiceTest` (adjusted)

**Interfaces:**
- Produces: `BoardRegistry.recordSuccess(Board, Instant, int openJobs, Set<String> countries, Set<String> families, long listBytes)`, `recordFailure(Board, Instant)` (becomes `DISABLED` at the limit), `markDemanded(Collection<Board>, Instant)`; a board is HOT if `last_demanded_at` is within 14 days.
- `size_cap_bytes` = clamp(2 x avg_list_bytes, floor, the 32 MB hard ceiling); the polite client uses it per board with the global caps as ceiling.

- [ ] **Step 1:** `BoardSchedulerTest` table: hot due after 6 h not 5 h; warm 24 h; cold 7 d; a `NEW` board is due immediately once; `DISABLED`/`PAUSED`/`DO_NOT_COLLECT` never; budget caps the count; most overdue first.
- [ ] **Step 2:** `BoardHistoryIT`: after a crawl the board's `open_jobs`, `countries`, `families`, `avg_list_bytes` are updated; five consecutive failures disable it; a success resets the counter.
- [ ] **Step 3:** Implement; `crawlAll()` crawls `dueBoards`; ClosureSweep behavior unchanged for crawled boards; `make verify` green; commit.

### Task 3: Per-board lock and the shared emergency interface

**Files:**
- Create: `ingest/BoardLocks.java`; `shared/EmergencyFetch.java`
- Modify: `ingest/CrawlService.java` (take the board lock around each board)
- Test: `BoardLocksIT`

**Interfaces:**
- Produces in `shared`: `public interface EmergencyFetch { FetchPlan plan(Set<String> titles, List<Place> places, int maxBoards); void run(FetchPlan plan, Consumer<BoardOutcome> progress); }` with records `Place(String country, String region, String city)`, `FetchPlan(List<PlannedBoard>)`, `PlannedBoard(String boardId, String company, String logoDomain)`, `BoardOutcome(String boardId, String company, String logoDomain, boolean ok, int jobsFound)`.
- `BoardLocks`: `boolean tryLock(boardId)` / `unlock` via `pg_try_advisory_lock` on a hash of the board id, session-scoped.

- [ ] **Step 1:** `BoardLocksIT`: a second connection cannot take a held lock; released after unlock; the normal crawl skips (does not fail on) a board held by an emergency fetch.
- [ ] **Step 2:** Implement; commit after `make verify`.

### Task 4: `EmergencyFetcher` in ingest

**Files:**
- Create: `ingest/EmergencyFetcher.java` (implements `shared.EmergencyFetch`), `ingest/BoardPicker.java`
- Test: `BoardPickerTest`, `EmergencyFetcherIT` (WireMock boards)

**Interfaces:**
- Consumes: Task 1-3 registry, scheduler data, `BoardLocks`, `JobFamilies` via `TitleFamilies`, existing adapters and `CrawlService` per-board pipeline.
- Produces: `BoardPicker.pick(titles, places, maxBoards)`: scores `ACTIVE` boards by overlap of learned `families`/`countries` with the user's titles/places times `log(1+open_jobs)`; excludes boards crawled in the last hour and locked ones; `NEW` boards take at most 20 percent of the slots; ties by oldest `last_crawled_at`.

- [ ] **Step 1:** `BoardPickerTest`: right families and country rank first; excluded boards never appear; NEW share capped; deterministic order.
- [ ] **Step 2:** `EmergencyFetcherIT`: fetched postings are upserted and markSeen'd; **no `crawl_board_success` row written and no closure** (a posting absent from the emergency fetch stays open); a failing board yields `ok=false` and does not stop the others; polite-client limits still apply (request counts); progress callback called once per board.
- [ ] **Step 3:** Implement reusing the per-board pipeline with a flag that skips the closure sweep and success record; `make verify` green; commit.

### Task 5: Fit rules sync fields and the demand check (backend)

**Files:**
- Create: `V11__fit_rules_confirmed.sql` (`ALTER TABLE fit_rules ADD COLUMN confirmed boolean NOT NULL DEFAULT false`); `accounts/FitDemand.java` (extract titles and places from fit-rules JSON), `accounts/DemandCheck.java`
- Modify: `StateValidator`, `StateService`, `StateController`, `JdbcStateRepository` (`confirmed` read/write; export includes it)
- Test: `FitDemandTest`, `DemandCheckIT`

**Interfaces:**
- Produces: `FitDemand.from(JsonNode fitRules): Demand(Set<String> titles, List<Place> places)` (throws `UnreadableFitRulesException` on an unknown shape); `DemandCheck.afterSave(UserId, boolean confirmed)`: if confirmed, counts open stored jobs matching titles/places with `AlertMatcher`; fewer than `seekfolio.crawl.emergency.min-matches` (5) calls `CrawlRequests.enqueue(...)` (Task 6).
- Frontend sends `{...rules, "confirmed": true}`; field names come from the app's saved shape (the worker maps and documents them).

- [ ] **Step 1:** `FitDemandTest`: titles and places read from the real saved shape (fixture copied from the app); an unreadable shape throws; salary/level changes leave titles+places unchanged.
- [ ] **Step 2:** `DemandCheckIT`: 4 matches queue, 5 do not; unconfirmed never queues; unrelated rule change does not queue a second request.
- [ ] **Step 3:** Implement; commit after `make verify`.

### Task 6: Request queue, crawl-worker mode and status endpoint

**Files:**
- Create: `V12__crawl_request.sql`; `shared/CrawlRequests.java` (interface: `enqueue(UserId, Demand)`, `statusOf(UserId)`); `ingest/JdbcCrawlRequests.java`, `ingest/CrawlRequestWorker.java`, `ingest/CrawlWorkerRunner.java` (mode `crawl-worker`); `accounts/CrawlStatusController.java`; Makefile target `crawl-worker` (guarded by `LIVE_CRAWL=yes`)
- Modify: `application.yml` (`seekfolio.crawl.emergency.{min-matches: 5, max-boards: 25, per-user-per-day: 3, per-hour-boards: 200, enabled: true}`), purge and cleanup (delete `crawl_request` rows older than 30 days)
- Test: `CrawlRequestsIT`, `CrawlRequestWorkerIT`, `CrawlStatusApiIT`

**Interfaces:**
- Produces: tables `crawl_request(id, user_id fk cascade, titles jsonb, places jsonb, fingerprint, status, boards_planned, boards_done, jobs_added, created_at, started_at, finished_at)` and `crawl_request_board(request_id fk cascade, board_id, company, logo_domain, ok, jobs_found, finished_at)`; one open request per user (partial unique index); `GET /api/me/crawl-status -> {"status","boardsPlanned","boardsDone","boards":[{"company","logoDomain","jobsFound"}]}` or `{"status":"NONE"}`.
- Worker: runs only with `seekfolio.mode=crawl-worker` (no web server), polls with a fixed delay, one request at a time; never starts in `serve` or one-shot `crawl` mode; calls the fetcher directly (no `shared.EmergencyFetch` needed any more, but the interface stays for tests). Production database roles: API user reads job tables and writes account and queue tables only; crawler user writes job tables (documented in Task 11).

- [ ] **Step 1:** Tests: fingerprint dedupe and daily cap; hourly global cap; a user reads only their own status (another user gets `NONE`); anonymous 401; worker marks `DONE`/`FAILED`, records per-board rows, and a thrown board error does not fail the request; cleanup deletes old rows; log hygiene (no titles/places).
- [ ] **Step 2:** Implement; ArchUnit green (accounts uses only `shared.CrawlRequests`; a test proves the serve-mode context starts no fetcher and no `PoliteHttpClient` call path); `make verify` green; commit.

### Task 7: Frontend: fit-rules sync and required onboarding

**Files:**
- Modify: `seekfolio-site/app.js` (onboarding gate, hide "Save and finish later" for new accounts), `session.js`, `account.js`
- Create: `seekfolio-site/sync.js`
- Test: `tools/fit-sync.test.mjs`, `tools/onboarding-gate.test.mjs`

**Interfaces:** `sync.pushFitRules(S)` PUTs `/api/me/state/fit-rules` (debounced 1 s) with `confirmed:true` only after the user finished onboarding or edited a rule; `GET /api/me/state` tells whether confirmed rules exist; the dev sign-in user is exempt (keeps samples).

- [ ] **Step 1:** Tests: a rule edit pushes once (debounced); unconfirmed defaults never push; a signed-in account without confirmed rules is routed to `#/welcome` and cannot leave until rules are confirmed; the dev user is not gated; onboarding completion pushes `confirmed:true`.
- [ ] **Step 2:** Implement; `npm test` and `make check` green; commit.

### Task 8: Frontend: no samples for real accounts, empty states

**Files:**
- Modify: `seekfolio-site/app.js`, `data.js` (sample data used only for the dev user)
- Test: `tools/empty-states.test.mjs`

**Interfaces:** the wording table in spec section 6, verbatim; a real account never renders the sample person, applications, messages or stats; the avatar shows the first letter of the email.

- [ ] **Step 1:** Tests per row of the table (text equality), sample names absent for a real account, present for the dev user, counts all zero.
- [ ] **Step 2:** Implement; `npm test` green; commit.

### Task 9: Frontend: bubble row replaces "Popping up now"

**Files:**
- Create: `seekfolio-site/crawl-bubbles.js`
- Modify: `seekfolio-site/app.js` (Today page row), `styles.css` only for the row (same place and height)
- Test: `tools/crawl-bubbles.test.mjs`

**Interfaces:** imports `createWorld/addBody/advance/radiusFor` from `bubbles-physics.js` unchanged; polls `GET /api/me/crawl-status` every 4 s only while status is `QUEUED` or `RUNNING`; shows newest matching jobs' company logos otherwise; `prefers-reduced-motion` renders a static row; logos via the existing `logos.js`.

- [ ] **Step 1:** Tests: row appears in the old row's place; a bubble added per finished board; polling stops at `DONE`; reduced motion static; no layout shift (height equal); old sliding row code removed.
- [ ] **Step 2:** Implement; `npm test` green; commit. (Owner views it in the browser before the next task.)

### Task 10: Seed import and probing (the only live-network piece)

**Files:**
- Create: `ingest/BoardProber.java`, `ingest/BoardImport.java`; Makefile targets `import-boards`, `probe-boards` (registry-based; both start with the `LIVE_CRAWL=yes` guard)
- Test: `BoardProberTest` (fakes and WireMock), `BoardImportTest`

**Interfaces:** `BoardProber.probe(String company, List<String> tokenGuesses): Optional<Board>` tries Greenhouse, Ashby, Lever (and Workday only from an explicit host) with one polite request each; inserts `NEW`; misses recorded in `board_probe_miss(company, probed_at)` and skipped for 30 days; never contacts a non-provider host; `DO_NOT_COLLECT` companies are skipped.

- [ ] **Step 1:** Tests: a hit inserts `NEW`; a miss is not retried inside 30 days; takedown boards skipped; token guesses validated by the id pattern; the Makefile guard refuses without `LIVE_CRAWL=yes`.
- [ ] **Step 2:** Implement; `make verify` green; commit.

### Task 11: Documentation and privacy updates

**Files:**
- Modify: `README.md`, `seekfolio-api/README.md`, `ingest/README.md`, `docs/legal/privacy-policy.md`, `docs/legal/data-retention-schedule.md`, `docs/legal/launch-compliance-checklist.md`

- [ ] **Step 1:** Document the registry, tiers, emergency crawl, new settings and make targets, and the module diagram; add `crawl_request` (titles and places, 30 days, cascades with the account) to the policy and the retention table; regenerate legal pages with `make legal`.
- [ ] **Step 2:** `make check` and `npm test` green; commit.

---

## Self-review

- **Spec coverage:** section 3 (registry, tiers, failures, allow-list) -> Tasks 1, 2; section 4 trigger -> Task 5, queue/worker/status -> Task 6, board choice and invariants -> Tasks 3, 4; section 5 -> Task 10; section 6 -> Tasks 7, 8, 9; section 7 -> logging and retention in Tasks 6, 11; section 8 tests -> in each task.
- **Consistency:** `EmergencyFetch` and its records defined in Task 3 are used unchanged in Tasks 4 and 6; `Board` fields are those of the current record plus registry metadata; migrations V10 (Task 1), V11 (Task 5), V12 (Task 6).
- **Order:** 1 -> 2 -> 3 -> 4 (ingest); 5 -> 6 (accounts, needs 3); 7 -> 8 -> 9 (frontend, 7 needs 5's `confirmed`); 10 last.
