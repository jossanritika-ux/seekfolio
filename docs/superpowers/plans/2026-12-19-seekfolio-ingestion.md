# SeekFolio Job Ingestion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the browser's 22-board fan-out with a Java service that crawls job sources on a schedule, normalizes and stores postings, and serves one read API — with no visible change to the frontend.

**Architecture:** Spring Boot modular monolith. `ingest` (adapters, normalizer, scheduler) depends one-way on `jobs` (domain, persistence, read API) through a repository port. PostgreSQL with Flyway migrations. The frontend's only change is `load()` in `live.js` becoming a single fetch.

**Tech Stack:** Java 21, Spring Boot 3.x, Maven, PostgreSQL, Flyway, JUnit 5, Testcontainers, WireMock, Node (for golden-fixture capture only).

**Spec:** `docs/superpowers/specs/2026-12-19-seekfolio-ingestion-design.md`

## Global Constraints

- **Frontend UI/UX must not change.** No edits to any file in `seekfolio-site/` except `live.js` (`load()` and `SOURCES` only) and `_headers` (CSP `connect-src` only). No CSS, markup, copy, token or layout change.
- **Job IDs must be byte-identical to today's.** `gh-<token>-<id>`, `as-<token>-<id>`, `lv-<token>-<id>`. `S.liveSaved`, `S.jobState`, `S.opened` and `S.apps` in users' `localStorage` key off these strings; changing the format silently destroys saved and hidden jobs.
- **Local git only.** No remote, no push, no hosted CI. Verification runs locally.
- **Repository lives at `~/code/seekfolio`.** Moved out of `~/Downloads` in Task 1.
- **Domain is `seekfolio.org`** (owner-registered via Porkbun). External testing
  uses `dev.seekfolio.org` via a `cloudflared` named tunnel pointed at Caddy —
  the apex stays free for a future real deployment. Nothing is pushed to a host;
  the tunnel serves from the laptop.
- Java 21 LTS. Maven. Package root `design.seekfolio`.
- `.gitignore` must cover `.env` — `HUNTER_API_KEY` currently sits in `SeekFolio/.env`.
- Postings are untrusted text: stored as plain text with HTML stripped, never as markup.
- `url` is emitted only when it matches `^https://`, else empty string.
- `salary` is emitted only for a stated yearly USD range with `min >= 30000` and `max >= min`, else `null`.
- Verified-email lookup ships **disabled by configuration**. No Hunter credit may be spent by this slice.
- **Security is a stated requirement of this slice, not a later concern.** No
  outbound request may target a host outside the source allow-list, or any
  private, loopback or link-local address, on any redirect hop. All SQL uses
  bound parameters. Posting text and contact data never reach logs. Secrets
  never reach a commit. Dependency and secret scanning run in local
  verification (Task 13).

## Review Focus

Input classes the spec implies but which no task's happy-path tests would exercise. Each has a test assigned to the task owning the code.

1. **Non-USD or non-yearly pay in description text** — "£90,000 – £110,000" or "$45 – $60 per hour" must yield `salary: null`, not a parsed range. → Task 5.
2. **A source returning well-formed JSON with a null/absent `title` or `url`** — must skip that posting without failing the whole crawl. → Task 6.
3. **A description containing `<script>` or other markup** — must be stored as inert plain text with tags stripped, never as markup. → Task 5.
4. **A future-dated or timezone-less `posted` value** — must not render as a negative age or false "posted today". `live.js:40` already guards `age >= 0`; the Java side must preserve it. → Task 5.
5. **The same `(source, source_job_id)` appearing twice within one crawl batch** — upsert must converge, not throw on a duplicate key. → Task 3.

---

## File Structure

```
~/code/seekfolio/
├── Makefile                                   # verify / check entry points
├── seekfolio-site/                            # untouched except live.js, _headers
├── seekfolio-prototype/                       # legacy, untouched
├── seekfolio-api/
│   ├── pom.xml
│   └── src/
│       ├── main/java/design/seekfolio/
│       │   ├── SeekfolioApiApplication.java
│       │   ├── jobs/
│       │   │   ├── Job.java                   # domain record
│       │   │   ├── Salary.java
│       │   │   ├── PostedPrecision.java
│       │   │   ├── JobRepository.java          # port; ingest writes through this
│       │   │   ├── JdbcJobRepository.java
│       │   │   ├── CrawlStatus.java            # fetchedAt + failedSources
│       │   │   ├── JobApiController.java       # GET /api/jobs
│       │   │   └── JobResponse.java            # DTO, shape fixed by live.js
│       │   ├── ingest/
│       │   │   ├── RawPosting.java
│       │   │   ├── SourceAdapter.java
│       │   │   ├── Normalizer.java
│       │   │   ├── SalaryParser.java
│       │   │   ├── HtmlToText.java
│       │   │   ├── LocationClassifier.java
│       │   │   ├── CrawlService.java
│       │   │   ├── CrawlScheduler.java
│       │   │   ├── ClosureSweep.java
│       │   │   ├── PoliteHttpClient.java
│       │   │   └── adapters/{Greenhouse,Ashby,Lever}Adapter.java
│       │   └── contacts/
│       │       └── HunterController.java       # ported, disabled by config
│       ├── main/resources/
│       │   ├── application.yml
│       │   └── db/migration/V1__job.sql, V2__crawl_status.sql
│       └── test/
│           ├── java/design/seekfolio/…
│           └── resources/fixtures/             # recorded source JSON + JS goldens
```

---

### Task 1: Foundations — repo move, local git, buildable Spring Boot app

**Files:**
- Create: `~/code/seekfolio/` (move of `~/Downloads/SeekFolio/`)
- Create: `.gitignore`, `README.md`, `Makefile`, `seekfolio-api/pom.xml`, `SeekfolioApiApplication.java`, `application.yml`
- Create: `.git/hooks/pre-commit`
- Test: `seekfolio-api/src/test/java/design/seekfolio/SeekfolioApiApplicationTest.java`

**Interfaces:**
- Consumes: nothing.
- Produces: `make verify` (full build + all tests), `make check` (unit tests only), a booting Spring Boot app on port 8081.

- [ ] **Step 1: Move the repository and initialise local git**

```bash
mkdir -p ~/code && mv ~/Downloads/SeekFolio ~/code/seekfolio && cd ~/code/seekfolio
git init
```

Write `.gitignore` covering: `.env`, `target/`, `.DS_Store`, `.idea/`, `*.log`. Verify `git status` does not list `.env`.

- [ ] **Step 2: Write the failing context-load test**

```java
@SpringBootTest
class SeekfolioApiApplicationTest {
    @Test void contextLoads() {}
}
```

- [ ] **Step 3: Run it to verify it fails**

Run: `cd seekfolio-api && ./mvnw test -Dtest=SeekfolioApiApplicationTest`
Expected: FAIL — no `pom.xml` / no application class.

- [ ] **Step 4: Create the Maven project and application class**

`pom.xml`: Spring Boot 3.x parent, Java 21, dependencies `spring-boot-starter-web`, `spring-boot-starter-jdbc`, `flyway-core`, `postgresql`, `spring-boot-starter-validation`; test scope `spring-boot-starter-test`, `testcontainers-postgresql`, `wiremock-standalone`. Pin exact versions to the latest stable at implementation time and record them in the commit message.

`SeekfolioApiApplication.java` — standard `@SpringBootApplication` main class.

`application.yml` — server port 8081, datasource from `SEEKFOLIO_DB_*` env vars, Flyway enabled.

- [ ] **Step 5: Run it to verify it passes**

Run: `./mvnw test -Dtest=SeekfolioApiApplicationTest`
Expected: PASS

- [ ] **Step 6: Add the Makefile and pre-commit hook**

`Makefile` targets: `check` → `cd seekfolio-api && ./mvnw -q test` (unit only, fast); `verify` → `cd seekfolio-api && ./mvnw verify` (includes Testcontainers integration tests).

`.git/hooks/pre-commit` runs `make check` and aborts the commit on non-zero exit. Make it executable.

- [ ] **Step 7: Write `README.md` — reproducible setup for a fresh machine**

Owner requirement: another laptop must be able to get from zero to a running
build by following this file. Sections, in order:

1. **Prerequisites with exact install commands.** State the versions verified
   on 2026-12-19 and that newer is expected to work:

```bash
# macOS (Homebrew)
brew install maven caddy cloudflared
# Java 21 LTS — verify with: java -version
# Docker — required for Testcontainers integration tests
```

   Verified: Java 21.0.8, Maven 3.10.3, Caddy 2.11.9, cloudflared 2026.12.2,
   Docker 29.1.4, Node 25.2.1, git 2.54.0. Note what each is needed for —
   Maven/Java for the build, Docker for Testcontainers, Node for the golden
   fixture capture in Task 4, Caddy for the same-origin reverse proxy, and
   cloudflared only for external testing via `dev.seekfolio.org`.

2. **Database setup** — the local PostgreSQL the app expects, and the
   `SEEKFOLIO_DB_*` environment variables it reads.
3. **Build and test** — `make check` (unit, fast) and `make verify` (full,
   needs Docker running).
4. **Running locally** — the API, the static site, and `caddy run` for the
   same-origin setup.
5. **Secrets** — that `.env` is git-ignored and must never be committed, and
   which variables belong in it.
6. **A note that this repository is intentionally local-only**: no remote, no
   push, no hosted CI.

- [ ] **Step 8: Add the module-boundary test**

Spec §3 requires the `ingest` → `jobs` dependency to be one-way and enforced
mechanically, not by convention. Add ArchUnit with a single rule:

```java
@Test void jobsModuleMustNotDependOnIngest() {
    // classes in design.seekfolio.jobs may not reference design.seekfolio.ingest
}
```

Run it; it passes trivially now and fails the moment someone reverses the
dependency.

- [ ] **Step 9: Commit**

```bash
git add -A
git commit -m "chore: move repo, init local git, scaffold Spring Boot API"
```

---

### Task 2: Job domain and schema

**Files:**
- Create: `jobs/Job.java`, `jobs/Salary.java`, `jobs/PostedPrecision.java`, `jobs/JobRepository.java`
- Create: `resources/db/migration/V1__job.sql`
- Test: `test/java/design/seekfolio/jobs/JobTest.java`

**Interfaces:**
- Consumes: Task 1 build.
- Produces:
  - `enum PostedPrecision { DATE, TIMESTAMP }`
  - `record Salary(long min, long max, String currency)`
  - `record Job(String id, String source, String sourceJobId, String company, String title, String location, String workplace, boolean foreignOnly, Instant postedAt, PostedPrecision postedPrecision, String url, String descriptionText, Salary salary, String contentHash, Instant firstSeenAt, Instant lastSeenAt, Instant closedAt)`
  - `interface JobRepository { void upsertAll(List<Job> jobs); List<Job> findAllOpen(); void closeNotSeenSince(String source, Instant cutoff); }`

**Note on cross-source dedupe (spec §5.3):** no task implements it, deliberately.
In slice 1 every company appears on exactly one board, so the natural key
`(source, source_job_id)` is sufficient and cross-source duplicates cannot occur.
Normalized `(company, title, location)` matching becomes necessary in slice 2,
when aggregator feeds introduce overlap, and belongs to that slice's plan.

- [ ] **Step 1: Write the failing test**

```java
@Test void contentHashIsStableAcrossEqualContent() { /* two Jobs with identical
    company/title/location/url/descriptionText/salary produce the same contentHash */ }
@Test void contentHashChangesWhenDescriptionChanges() { }
@Test void salaryIsNullWhenNotStated() { }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest=JobTest`
Expected: FAIL — types do not exist.

- [ ] **Step 3: Implement the records and `Job.contentHash` computation**

`contentHash` is a SHA-256 hex digest over the concatenation of `company`, `title`, `location`, `workplace`, `url`, `descriptionText` and the salary range — the fields whose change means the posting genuinely changed. It deliberately excludes `lastSeenAt` so re-seeing an unchanged posting is a no-op write.

- [ ] **Step 4: Write `V1__job.sql`**

Table `job` with the columns in spec §5.2, `UNIQUE (source, source_job_id)`, and indexes on `closed_at` and `posted_at`.

- [ ] **Step 5: Run to verify tests pass**

Run: `./mvnw test -Dtest=JobTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git commit -am "feat(jobs): job domain record and schema"
```

---

### Task 3: Job persistence

**Files:**
- Create: `jobs/JdbcJobRepository.java`
- Test: `test/java/design/seekfolio/jobs/JdbcJobRepositoryIT.java`

**Interfaces:**
- Consumes: `JobRepository` and `Job` from Task 2.
- Produces: a Spring bean implementing `JobRepository`, backed by PostgreSQL.

- [ ] **Step 1: Write the failing integration test**

Testcontainers PostgreSQL, Flyway-migrated. Tests:

```java
@Test void upsertInsertsNewJob() { }
@Test void upsertOnExistingNaturalKeyUpdatesAndBumpsLastSeenAt() { }
@Test void upsertWithUnchangedContentHashDoesNotChangeUpdatedFields() { }
@Test void duplicateNaturalKeyWithinOneBatchConvergesWithoutError() {
    // Review Focus #5: two Jobs with the same (source, sourceJobId) in one
    // upsertAll call — last one wins, no exception.
}
@Test void findAllOpenExcludesClosedJobs() { }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw verify -Dit.test=JdbcJobRepositoryIT`
Expected: FAIL — no implementation.

- [ ] **Step 3: Implement `JdbcJobRepository`**

`upsertAll` uses `INSERT … ON CONFLICT (source, source_job_id) DO UPDATE`, setting `last_seen_at` always and the content columns only when `content_hash` differs. De-duplicate the incoming batch by natural key before the statement so one batch cannot conflict with itself.

- [ ] **Step 4: Run to verify passes**

Run: `./mvnw verify -Dit.test=JdbcJobRepositoryIT`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git commit -am "feat(jobs): postgres repository with content-hash-aware upsert"
```

---

### Task 4: Fixtures and JS golden capture

**Files:**
- Create: `seekfolio-api/src/test/resources/fixtures/raw/{greenhouse,ashby,lever}-*.json`
- Create: `seekfolio-api/src/test/resources/fixtures/golden/normalized-*.json`
- Create: `tools/capture-goldens.mjs`
- Modify: `seekfolio-site/live.js:65` — add `export` to the `SOURCES` declaration (removed again in Task 11)

**Interfaces:**
- Consumes: the existing `seekfolio-site/live.js`.
- Produces: recorded source payloads, and golden normalized output produced by **the current JS implementation**, which Task 5 asserts the Java normalizer reproduces. This is the automated guard on the no-UI-change constraint.

- [ ] **Step 1: Record real source payloads**

Fetch one real response per source (Greenhouse board + one job detail, Ashby board, Lever postings) and save verbatim under `fixtures/raw/`. Hand-add edge-case fixtures covering Review Focus items 1–4: non-USD pay, hourly pay, a null `title`, a null/`http://` `url`, a `<script>` in the description, and a future-dated `posted`.

- [ ] **Step 2: Write `tools/capture-goldens.mjs`**

A Node script that runs every `fixtures/raw/*.json` through the matching
`SOURCES` function in `seekfolio-site/live.js` and writes the resulting job
objects to `fixtures/golden/`.

**Ruling — two blockers the plan originally missed, and how to clear them:**

1. **`SOURCES` is not exported.** `live.js` exports only `BOARDS`, `DOMAINS`,
   `matchesTitle`, `fitFor`, `skillsIn` and `createLive`; `SOURCES`, `toText`,
   `salaryFromText`, `base` and `safeUrl` are module-private, so the script
   cannot import them. Add the single keyword `export` to the `SOURCES`
   declaration. This is permitted under the UI constraint — it changes no
   rendered output — and it is self-resolving, because Task 11 deletes
   `SOURCES` entirely and the export disappears with it.

2. **`SOURCES` functions perform real network calls** via `getJson`, so they
   cannot simply be handed a fixture. The script must assign a stub to
   `globalThis.fetch` that resolves each requested URL to the matching file in
   `fixtures/raw/`. This is what makes the golden the output of the *real* code
   path rather than a reimplementation of it, which is the entire point of the
   parity guard.

`live.js` also uses `DOMParser`, absent in Node: supply a DOM shim (`linkedom`
or `jsdom`) in the script. Do not modify `live.js` for this.

- [ ] **Step 3: Run it and commit the goldens**

Run: `node tools/capture-goldens.mjs`
Expected: one golden file per raw fixture; inspect two by hand to confirm they match what the running app shows today.

- [ ] **Step 4: Commit**

```bash
git add tools/ seekfolio-api/src/test/resources/fixtures/
git commit -m "test: record source fixtures and JS golden output"
```

---

### Task 5: Normalizer

**Files:**
- Create: `ingest/RawPosting.java`, `ingest/Normalizer.java`, `ingest/SalaryParser.java`, `ingest/HtmlToText.java`, `ingest/LocationClassifier.java`
- Test: `test/java/design/seekfolio/ingest/{SalaryParserTest,HtmlToTextTest,LocationClassifierTest,NormalizerParityTest}.java`

**Interfaces:**
- Consumes: `Job`, `Salary`, `PostedPrecision` (Task 2); goldens (Task 4).
- Produces:
  - `record RawPosting(String id, String source, String sourceJobId, String company, String title, String location, String workplace, String postedRaw, String url, String descriptionHtml, Salary statedSalary)`

**Ruling — who builds the job ID.** The **adapter** constructs the final ID
string (`gh-figma-4512003`) and passes it as `RawPosting.id`; `Normalizer`
copies it through unchanged. The prefix is source-specific and the board token
is known only to the adapter, so ownership belongs there. Task 6's
`buildsIdInLegacyFormat` test is the authority on the format.
  - `Job Normalizer.normalize(RawPosting raw)`
  - `Optional<Salary> SalaryParser.fromText(String text)`
  - `String HtmlToText.convert(String html)`
  - `boolean LocationClassifier.isForeignOnly(String location, String country)`

- [ ] **Step 1: Write the failing unit tests**

```java
// SalaryParserTest — values taken from live.js:50-55
@Test void parsesStatedYearlyUsdRange() { /* "$150,000 - $180,000" -> 150000..180000 */ }
@Test void rejectsRangeBelowThirtyThousandFloor() { }
@Test void rejectsNonUsdCurrency() { /* Review Focus #1: "£90,000 – £110,000" -> empty */ }
@Test void rejectsHourlyRate() { /* Review Focus #1: "$45 - $60 per hour" -> empty */ }

// HtmlToTextTest — mirrors live.js:44-45
@Test void stripsScriptTagsToInertText() { /* Review Focus #3 */ }
@Test void convertsListItemsToBulletLines() { }
@Test void collapsesRepeatedBlankLines() { }

// LocationClassifierTest — mirrors live.js:106-107
@Test void treatsUsStateAbbreviationAsDomestic() { }
@Test void treatsLondonOnlyAsForeign() { }
@Test void treatsUsAndAbroadAsDomestic() { }

// NormalizerTest
@Test void datelessPostingGetsDatePrecision() { }
@Test void futureDatedPostingIsClampedToNow() { /* Review Focus #4 */ }
@Test void nonHttpsUrlBecomesEmptyString() { }
```

- [ ] **Step 2: Write the failing parity test**

```java
// NormalizerParityTest — the guard on "UI must not change"
@ParameterizedTest @MethodSource("fixtures")
void javaNormalizerMatchesJsGolden(String fixtureName) {
    // normalize fixtures/raw/<name>.json, compare field-by-field with
    // fixtures/golden/normalized-<name>.json; assert id, company, title,
    // location, workplace, foreign, posted, url, text and salary all match.
}
```

- [ ] **Step 3: Run to verify both fail**

Run: `./mvnw test -Dtest='*Normalizer*,SalaryParser*,HtmlToText*,LocationClassifier*'`
Expected: FAIL — types do not exist.

- [ ] **Step 4: Implement the normalizer and its helpers**

Port the logic from `live.js` faithfully: `salaryFromText` (`live.js:50`), `toText` (`live.js:44`), the `ABROAD`/`US` patterns (`live.js:106`), `safeUrl` (`live.js:46`). Use jsoup for HTML→text. Future-dated `posted` is clamped to now so age can never be negative, matching the `age >= 0` guard at `live.js:40`.

- [ ] **Step 5: Run to verify all pass**

Expected: PASS, parity test included.

- [ ] **Step 6: Commit**

```bash
git commit -am "feat(ingest): normalizer with JS parity tests"
```

---

### Task 6: Source adapters

**Files:**
- Create: `ingest/SourceAdapter.java`, `ingest/adapters/{Greenhouse,Ashby,Lever}Adapter.java`
- Test: `test/java/design/seekfolio/ingest/adapters/*AdapterTest.java`

**Interfaces:**
- Consumes: `RawPosting` (Task 5).
- Produces: `interface SourceAdapter { String name(); List<RawPosting> fetch(); }`, one implementation per source, plus `interface PoliteHttpClient { String getBody(String url); }`.

**Ruling — the PoliteHttpClient interface is defined here, implemented in Task 7.**
Task 6 runs before Task 7 but its adapters need the client. This task creates the
**interface only** and tests the adapters against a stub; Task 7 supplies the
real implementation with rate limiting, robots.txt and the SSRF allow-list.
Adapters must never construct an HTTP client directly — all outbound traffic
goes through this interface, which is what makes Task 7's security guards
unbypassable.

- [ ] **Step 1: Write the failing adapter tests**

WireMock serving `fixtures/raw/`. Per adapter:

```java
@Test void parsesBoardIntoRawPostings() { }
@Test void buildsIdInLegacyFormat() { /* Global Constraint: "gh-figma-4512003" exactly */ }
@Test void skipsPostingWithNullTitle() { /* Review Focus #2 */ }
@Test void skipsPostingWithNullUrlWithoutFailingTheBatch() { /* Review Focus #2 */ }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest='*AdapterTest'`
Expected: FAIL

- [ ] **Step 3: Implement the three adapters**

Direct ports of `SOURCES.greenhouse`, `SOURCES.ashby` and `SOURCES.lever` (`live.js:76-102`), including each one's title and freshness filters and its ID prefix. Greenhouse fetches the board list then per-job detail; take the company/board token list from `BOARDS` (`live.js:7`), minus the Workday entries already filtered out.

- [ ] **Step 4: Run to verify passes**

Expected: PASS

- [ ] **Step 5: Commit**

```bash
git commit -am "feat(ingest): greenhouse, ashby and lever adapters"
```

---

### Task 7: Polite HTTP client and crawl service

**Files:**
- Create: `ingest/PoliteHttpClient.java`, `ingest/CrawlService.java`, `ingest/CrawlScheduler.java`, `jobs/CrawlStatus.java`
- Create: `resources/db/migration/V2__crawl_status.sql`
- Test: `test/java/design/seekfolio/ingest/{PoliteHttpClientTest,CrawlServiceTest}.java`

**Interfaces:**
- Consumes: `SourceAdapter` (Task 6), `Normalizer` (Task 5), `JobRepository` (Task 2).
- Produces:
  - `CrawlResult CrawlService.crawlAll()` where `record CrawlResult(Instant fetchedAt, List<String> failedSources, int jobsUpserted)`
  - `record CrawlStatus(Instant fetchedAt, List<String> failedSources)` persisted in table `crawl_status`.

- [ ] **Step 1: Write the failing tests**

```java
// PoliteHttpClientTest
@Test void sendsIdentifyingUserAgent() { }
@Test void respectsPerSourceRateLimit() { }
@Test void backsOffExponentiallyOn429() { }
@Test void opensCircuitAfterRepeatedFailures() { }
@Test void refusesPathDisallowedByRobotsTxt() { }
@Test void refusesHostNotOnTheAllowList() { }
@Test void refusesPrivateAndLoopbackAddresses() {
    // SSRF: 127.0.0.1, 169.254.169.254 (cloud metadata), 10.0.0.0/8,
    // 192.168.0.0/16, ::1 — all rejected before the request is made.
}
@Test void refusesRedirectToDisallowedHost() {
    // an allow-listed host must not be able to 302 us onto an internal one
}
@Test void refusesNonHttpsScheme() { }

// CrawlServiceTest
@Test void oneFailingSourceDoesNotPreventOthersFromStoring() { }
@Test void failedSourceNamesAppearInCrawlResult() { }
@Test void greenhouseDetailIsSkippedWhenContentHashUnchanged() { }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest='PoliteHttpClientTest,CrawlServiceTest'`
Expected: FAIL

- [ ] **Step 3: Implement `PoliteHttpClient`**

Wraps `java.net.http.HttpClient`. **Host allow-list enforced on every request**
(see the SSRF note below). Per-host token-bucket rate limit, `User-Agent: SeekFolio/1.0 (+https://seekfolio.org; contact@seekfolio.org)`, cached `robots.txt` check per host, exponential backoff with jitter on 429/5xx, and a per-source circuit breaker that opens after N consecutive failures. Exact limits in `application.yml`, not hard-coded.

**SSRF — why the allow-list is required.** Greenhouse's flow fetches a board
list and then follows a per-job URL **taken from the API response**. Any adapter
that requests a URL supplied by an upstream payload is an SSRF primitive: a
compromised or hostile response could point the crawler at
`169.254.169.254` (cloud metadata), a loopback admin port, or an internal
service. The client therefore resolves and checks every target — including
every redirect hop — against an allow-list of source hosts, rejects private,
loopback and link-local addresses, and refuses any non-HTTPS scheme. Adapters
may not bypass the client.

- [ ] **Step 4: Implement `CrawlService` and `CrawlScheduler`**

`crawlAll` runs each adapter independently, collecting failures rather than propagating them, normalizes, and writes through `JobRepository.upsertAll`. Persist the resulting `CrawlStatus`. `CrawlScheduler` is a `@Scheduled` job every 30 minutes, staggered per source, disabled in tests.

- [ ] **Step 5: Write `V2__crawl_status.sql`**

Single-row table holding `fetched_at` and `failed_sources` (text array).

- [ ] **Step 6: Run to verify passes**

Expected: PASS

- [ ] **Step 7: Commit**

```bash
git commit -am "feat(ingest): polite http client, crawl service and scheduler"
```

---

### Task 8: Closure sweep

**Files:**
- Create: `ingest/ClosureSweep.java`
- Test: `test/java/design/seekfolio/ingest/ClosureSweepIT.java`

**Interfaces:**
- Consumes: `JobRepository.closeNotSeenSince` (Task 2), `CrawlService` (Task 7).
- Produces: `void ClosureSweep.run()`, invoked at the end of each successful crawl.

- [ ] **Step 1: Write the failing integration test**

```java
@Test void jobAbsentFromThreeConsecutiveCrawlsIsClosed() { }
@Test void jobAbsentFromTwoCrawlsStaysOpen() { }
@Test void jobIsNotClosedWhenItsSourceFailedTheCrawl() {
    // a failed source means "unknown", not "gone" — closing on it would
    // wrongly mark every posting at that company as closed.
}
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw verify -Dit.test=ClosureSweepIT`
Expected: FAIL

- [ ] **Step 3: Implement `ClosureSweep`**

Sets `closed_at` where `last_seen_at` predates the last three successful crawls **of that source**. Sources that failed the current crawl are excluded entirely.

- [ ] **Step 4: Run to verify passes**

Expected: PASS

- [ ] **Step 5: Commit**

```bash
git commit -am "feat(ingest): closure sweep for vanished postings"
```

---

### Task 9: Read API

**Files:**
- Create: `jobs/JobApiController.java`, `jobs/JobResponse.java`
- Modify: `application.yml` (rate limit, CORS origin)
- Test: `test/java/design/seekfolio/jobs/JobApiContractTest.java`

**Interfaces:**
- Consumes: `JobRepository.findAllOpen()` (Task 2), `CrawlStatus` (Task 7).
- Produces: `GET /api/jobs` returning the shape fixed in spec §4.1.

- [ ] **Step 1: Write the failing contract test**

```java
// The automated guard on the frontend contract.
@Test void responseContainsExactlyTheFieldsLiveJsConsumes() {
    // top level: fetchedAt, failedSources, jobs
    // each job: id, company, title, location, workplace, foreign, posted,
    //           postedPrecision, url, text, salary
    // assert no extra fields and no missing fields
}
@Test void salaryIsNullNotAbsentWhenUnstated() { }
@Test void emptyDatabaseReturns200WithEmptyJobsArray() {
    // live.js already turns an empty array into its existing error panel
}
@Test void staleCrawlStillServesLastGoodSnapshotWithTrueFetchedAt() { }
@Test void respondsWithEtagAndHonoursIfNoneMatch() { }
@Test void rejectsRequestsOverThePerIpRateLimit() { }
@Test void corsAllowsOnlyTheConfiguredOrigin() { }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest=JobApiContractTest`
Expected: FAIL

- [ ] **Step 3: Implement `JobResponse` and `JobApiController`**

`JobResponse` maps `Job` to the legacy wire shape: `foreignOnly` → `foreign`, `descriptionText` → `text`, `postedAt` → `posted`, `Salary` → `{min,max}` or `null`. Response cached in memory and rebuilt when a crawl completes; ETag over the payload. Per-IP rate limit and a single configured CORS origin.

- [ ] **Step 4: Run to verify passes**

Expected: PASS

- [ ] **Step 5: Commit**

```bash
git commit -am "feat(jobs): GET /api/jobs read endpoint"
```

---

### Task 10: Hunter proxy — ported and disabled

**Files:**
- Create: `contacts/HunterController.java`
- Test: `test/java/design/seekfolio/contacts/HunterControllerTest.java`

**Interfaces:**
- Consumes: `PoliteHttpClient` (Task 7).
- Produces: `GET /api/hunter?domain=…`, returning `503 {"error":"no_key"}` while disabled.

**Note — deliberate deviation from spec §5.5:** the 30-day PostgreSQL TTL cache is *not* built here. While the feature is disabled it would be dead code holding a schema for data it never receives. The port keeps today's in-memory cache; the persistent TTL cache and its retention/deletion machinery belong to slice 5, when the feature is switched on. Flagged for the owner's agreement.

- [ ] **Step 1: Write the failing tests**

```java
@Test void returns503NoKeyWhenFeatureDisabled() { }
@Test void rejectsDomainOutsideTheAllowList() { /* 400 unknown_domain */ }
@Test void rejectsRequestMissingTheXSeekFolioHeader() { /* 403 */ }
@Test void neverCallsHunterWhileDisabled() { /* no outbound request: no credit spent */ }
@Test void returnsOnlyValidPersonalAddressesWhenEnabled() { }
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest=HunterControllerTest`
Expected: FAIL

- [ ] **Step 3: Implement `HunterController`**

Port `hiring_team` and the guards from `server.py`: domain allow-list, required `X-SeekFolio: 1` header, and filtering to `verification.status == "valid"` and `type == "personal"`. Gate every outbound call behind `seekfolio.contacts.enabled`, **default `false`**. Error codes must match the keys `PROBLEMS` expects at `live.js:152` — `no_key`, `bad_key`, `quota`, `rate_limit`.

- [ ] **Step 4: Run to verify passes**

Expected: PASS

- [ ] **Step 5: Commit**

```bash
git commit -am "feat(contacts): port hunter proxy, disabled by default"
```

---

### Task 11: Frontend swap and visual verification

**Files:**
- Modify: `seekfolio-site/live.js` — `SOURCES` removed, `load()` rewritten
- Modify: `seekfolio-site/_headers` — `connect-src` reduced to `'self'`
- Modify: `seekfolio-site/index.html` — CSP `<meta>` `connect-src` reduced to `'self'`

**Interfaces:**
- Consumes: `GET /api/jobs` (Task 9).
- Produces: a frontend that renders identically from the new API.

- [ ] **Step 1: Capture the "before" state**

With the current prototype running, screenshot the Jobs list and one job detail page. These are the comparison baseline for Step 5.

- [ ] **Step 2: Rewrite `load()` in `live.js`**

Replace the `Promise.allSettled(BOARDS.map(…))` fan-out with a single `getJson("/api/jobs")`. Set `L.jobs` from `jobs`, `L.failed` from `failedSources`, and `L.at` from `new Date(fetchedAt)`. Delete the `SOURCES` object. Change nothing else — not `fitFor`, not `skillsIn`, not `matchesTitle`, not any view function.

- [ ] **Step 3: Tighten both CSP declarations**

Remove `https://boards-api.greenhouse.io`, `https://api.ashbyhq.com` and `https://api.lever.co` from `connect-src` in `_headers` **and** in the `<meta http-equiv="Content-Security-Policy">` at `index.html:7`, leaving `'self'`. Both must change together or the browser enforces the stricter of the two and the API call is blocked.

- [ ] **Step 4: Serve the API same-origin behind Caddy**

Create a `Caddyfile` at the repo root: static site from `seekfolio-site/` at `/`,
`reverse_proxy /api/* localhost:8081`, and a `header` block replicating every
header in `seekfolio-site/_headers` (CSP, HSTS, `X-Content-Type-Options`,
`Referrer-Policy`, `Permissions-Policy`, COOP, `X-Frame-Options`).

**Why the header block is required, not optional:** `_headers` is a Cloudflare
Pages feature. `python -m http.server` and any plain static server ignore it
entirely, so without this the app runs with none of its security headers except
the `<meta>` CSP in `index.html:7`. Caddy is what makes local and tunnelled runs
match the deployed security posture.

Document in `seekfolio-api/README.md`: `caddy run` for local, and the
`cloudflared` named-tunnel setup mapping `dev.seekfolio.org` to Caddy for
external testing.

- [ ] **Step 4b: Verify the headers actually land**

Run: `curl -sI https://dev.seekfolio.org/ | grep -iE 'content-security|strict-transport|x-frame'`
Expected: all three present, matching `_headers`.

- [ ] **Step 5: Verify the UI is unchanged**

Start the API and the site, load both screens, screenshot again, and compare against Step 1. Check explicitly: card layout, fit-rule rows, "Fetched at …" line, the failed-source banner, pagination, and that a previously saved job is still saved — which proves job IDs survived.

- [ ] **Step 6: Commit**

```bash
git commit -am "feat(site): load jobs from the API; tighten CSP"
```

---

### Task 12: End-to-end verification

**Files:**
- Test: `test/java/design/seekfolio/CrawlToApiIT.java`

**Interfaces:**
- Consumes: everything above.

- [ ] **Step 1: Write the failing end-to-end test**

```java
// WireMock sources + Testcontainers postgres, full path.
@Test void crawlStoresNormalizedJobsAndApiServesThem() { }
@Test void vanishedPostingDisappearsFromApiAfterThreeCrawls() { }
@Test void partialSourceFailureSurfacesInFailedSourcesButJobsStillServe() { }
```

- [ ] **Step 2: Run to verify failure, then make it pass**

Run: `./mvnw verify -Dit.test=CrawlToApiIT`

- [ ] **Step 3: Run the full suite**

Run: `make verify`
Expected: all unit and integration tests pass.

- [ ] **Step 4: Commit**

```bash
git commit -am "test: end-to-end crawl-to-api verification"
```

---

### Task 13: Security hardening

**Files:**
- Modify: `seekfolio-api/pom.xml` (dependency scanning), `application.yml`
- Create: `seekfolio-api/src/main/java/design/seekfolio/shared/JacksonConfig.java`
- Create: `.git/hooks/pre-commit` (extend with secret scan)
- Test: `test/java/design/seekfolio/security/{LogHygieneTest,SqlInjectionTest,JacksonHardeningTest}.java`

**Interfaces:**
- Consumes: everything above.
- Produces: no new application interface; hardens existing ones.

- [ ] **Step 1: Write the failing security tests**

```java
// LogHygieneTest
@Test void crawlLogsDoNotContainFullDescriptionText() { }
@Test void hunterResponsesAreNeverLogged() {
    // contact data must not reach logs at any level, including DEBUG
}
@Test void databaseCredentialsNeverAppearInLogsOrErrorResponses() { }

// SqlInjectionTest
@Test void jobFieldsContainingSqlMetacharactersRoundTripIntact() {
    // a posting titled  Designer'); DROP TABLE job;--  stores and reads back
    // verbatim, proving parameter binding rather than concatenation
}

// JacksonHardeningTest
@Test void polymorphicDeserializationIsDisabled() { }
@Test void unknownJsonPropertiesDoNotFailButAreNotBound() { }
@Test void oversizedResponseBodyIsRejected() {
    // a source returning a multi-gigabyte body must be cut off, not buffered
}
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest='design.seekfolio.security.*'`
Expected: FAIL

- [ ] **Step 3: Implement the hardening**

- `JacksonConfig`: default typing disabled, `FAIL_ON_UNKNOWN_PROPERTIES` off,
  and a maximum response body size enforced in `PoliteHttpClient`.
- Logging: a redaction policy ensuring posting text and any contact data are
  never logged; error responses carry no stack traces or datasource detail.
- Confirm every `JdbcJobRepository` statement uses bound parameters; the test
  above is the proof.

- [ ] **Step 4: Add dependency and secret scanning to local verification**

Add OWASP `dependency-check-maven` to the `verify` lifecycle, failing on CVSS ≥ 7.
Extend `.git/hooks/pre-commit` with a secret scan (`gitleaks` if available, else
a grep for `HUNTER_API_KEY`, `-----BEGIN`, and `password=` in staged content)
that aborts the commit on a hit.

**Why local rather than Dependabot:** nothing is pushed, so hosted scanning
cannot run. These checks must happen on the laptop or not at all.

- [ ] **Step 5: Run to verify passes**

Run: `make verify`
Expected: PASS, including the dependency scan.

- [ ] **Step 6: Commit**

```bash
git commit -am "feat(security): SSRF guards, log hygiene, dependency and secret scanning"
```

- [ ] **Step 7: Run the security review skill over the whole branch**

Invoke the `security-review` skill against the full branch diff and triage every
finding before the branch is considered done.

---

### Task 14: As-built system design in the READMEs

**Files:**
- Modify: `README.md` (add a System Design section near the top, after Prerequisites)
- Create: `seekfolio-api/README.md`
- Create: `seekfolio-api/src/main/java/design/seekfolio/ingest/README.md`
- Create: `seekfolio-api/src/main/java/design/seekfolio/jobs/README.md`

**Interfaces:**
- Consumes: the finished implementation of Tasks 1–13.
- Produces: no code. Documentation only.

**Purpose and the distinction that matters.** The spec at
`docs/superpowers/specs/2026-12-19-seekfolio-ingestion-design.md` records what we
*intended* to build, before implementation. This task records what was *actually
built*, after. The two differ — rulings during execution changed real decisions
(ID construction moved to the adapter, `PoliteHttpClient` was split across two
tasks, `SOURCES` gained a temporary export, Flyway was pinned below latest). A
reader six months from now needs the as-built version, and should not have to
reconstruct it by reading a spec plus a ledger plus thirteen commits.

**Diagrams must be ASCII, not Mermaid.** This repository is local-only with no
remote, so there is no GitHub or GitLab to render a Mermaid block — it would
display as raw source in every viewer the owner actually uses. ASCII renders
everywhere, including `cat` and a plain editor.

- [ ] **Step 1: Write the root `README.md` System Design section**

Covers, for someone who has never seen the project:
- What SeekFolio is and what problem the backend solves (one paragraph: the
  browser used to fan out to 22 job boards per page load; it now calls one API).
- An ASCII diagram of the whole system: browser → Caddy → static site and
  `/api/jobs` → Spring Boot → PostgreSQL, with the scheduled crawler reaching
  out to the source boards.
- The request path for a user opening the Jobs page, and separately the crawl
  path, since they are independent.
- A table of the modules and their one-line responsibilities, linking to the
  per-module READMEs.
- What is deliberately NOT built yet, with a pointer to the slice order in the
  spec: accounts, billing, server-side matching, documents, outreach.

- [ ] **Step 2: Write `seekfolio-api/README.md`**

The service-level view: module boundaries and the enforced one-way
`ingest → jobs` dependency (and the ArchUnit rule that holds it), the
configuration surface and every environment variable, the `/api/jobs` contract
with a real example response, how to run and test it, and the security posture
in one place — SSRF allow-list, rate limiting, CORS, log hygiene, secret
handling.

- [ ] **Step 3: Write the two module READMEs**

`ingest/README.md`: how a crawl runs end to end, how to add a new source adapter
(the most likely future change — slice 2 adds aggregator feeds), the politeness
and SSRF rules an adapter must not bypass, and the normalizer's parity-test
guarantee against the JS implementation.

`jobs/README.md`: the `Job` aggregate and schema, the natural key and
content-hash upsert, the posting lifecycle (`first_seen_at` → `last_seen_at` →
`closed_at`), and why `posted_precision` exists — that losing it would make the
24-hour "Popping up now" row display postings it cannot honestly time.

- [ ] **Step 4: Verify every documented claim against the code**

Each environment variable, file path, command and the example API response must
be checked against the implementation as built, not against the plan. Run each
documented command. Correct the document where it disagrees with reality —
never the reverse.

- [ ] **Step 5: Commit**

```bash
git commit -am "docs: as-built system design across README files"
```
