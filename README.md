# SeekFolio

Job search for designers. A static site (`seekfolio-site/`) backed by a Java
ingestion and search API (`seekfolio-api/`).

The code lives on GitHub. The database is on Neon, the API runs on Render, and
the site is served by Cloudflare Pages. See [Hosting overview](#hosting-overview).
Docker is used on a developer machine only (local database and integration tests).

## Analytics and heatmaps

Both need a sign-in to the accounts that own them.

- **Heatmaps** (Microsoft Clarity): <https://clarity.microsoft.com/projects/view/zzdsvtlbf7/heatmaps>
- **Recordings and behaviour** (Microsoft Clarity): <https://clarity.microsoft.com/projects/view/zzdsvtlbf7/dashboard>
- **Visits and page views** (Cloudflare Web Analytics): <https://dash.cloudflare.com/?to=/:account/web-analytics>

Clarity records only visitors who press **Allow** on the cookie banner.

## Hosting overview

| Piece | Where | What it does |
| --- | --- | --- |
| Source code | GitHub | the only shared copy; clone it on any machine |
| Front end | Cloudflare Pages | serves `seekfolio-site/` (built into `dist/` by `tools/prepare-pages.sh`) |
| `/api/*` proxy | Cloudflare Pages Function (`functions/api/[[path]].js`) | forwards API calls to Render so the browser only talks to the site's own origin |
| API | Render, from the `Dockerfile` image | the Spring Boot API in `seekfolio-api/`, `prod` profile; never crawls |
| Database | Neon (PostgreSQL) | stores jobs and accounts; two roles, `seekfolio_api` (Render) and `seekfolio_crawl` (the crawler) |
| Crawler | any machine you choose, on a schedule | `make crawl LIVE_CRAWL=yes`, writes to Neon as `seekfolio_crawl`; see [Crawling the hosted database](#crawling-the-hosted-database-neon) |
| Docker | a developer machine only | the local PostgreSQL container and Testcontainers (`make verify`); nothing in production runs from your Docker |

Render and Cloudflare settings (not kept in the repository):

- **Render** needs `SPRING_PROFILES_ACTIVE=prod`, `SEEKFOLIO_BIND_ADDRESS=0.0.0.0`,
  `SPRING_DATASOURCE_URL` (the Neon direct host, `?sslmode=require`) with `SEEKFOLIO_DB_USER` /
  `SEEKFOLIO_DB_PASSWORD` (the `seekfolio_api` role), `SEEKFOLIO_API_CLIENT_ADDRESS_HEADER` /
  `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET`, `SEEKFOLIO_API_CORS_ORIGIN`, `SEEKFOLIO_PUBLIC_BASE_URL`,
  `SEEKFOLIO_UNSUBSCRIBE_SECRET` (32+ characters), `SEEKFOLIO_DATA_KEY` and the
  `SEEKFOLIO_MAIL_*` settings. Production sends mail through Brevo's SMTP service (any SMTP provider
  works; the settings are the `SEEKFOLIO_MAIL_*` variables).
  The prod profile refuses to start when a required one is missing. `PORT` is set by Render.
  Because the proxy sits in front, `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` must equal the
  Pages `PROXY_SECRET` (see the comments in `application.yml` and `application-prod.yml`).
- **`SEEKFOLIO_DATA_KEY`** encrypts the stored profile and resume text (AES-256-GCM, in the application, before
  they reach the database). Generate it once with `openssl rand -base64 32` and paste it into Render. **Losing it
  makes every stored resume and profile unreadable**: keep a copy in a password manager, and never commit it or
  paste it into chat. The prod profile refuses to start without a valid one (base64 of 32 bytes, and not the
  development key). An older plaintext row is still read, and is encrypted by its next save.
  *Rotation:* generate a new key, set it as `SEEKFOLIO_DATA_KEY`, and move the old value to
  `SEEKFOLIO_DATA_KEY_PREVIOUS` (decrypt-only; each stored document names the key that sealed it). Rows are
  rewritten with the new key lazily, when they are next saved; keep the previous key until you are sure none
  remain that you still need, because a row sealed with a key that is no longer set cannot be read.
- **Cloudflare Pages** needs `API_ORIGIN` (the Render service URL) and `PROXY_SECRET`
  as project bindings. Deploy from the repository root so `functions/` is included:
  `sh tools/prepare-pages.sh && npx wrangler pages deploy dist --project-name <name>`.
- **Neon** is set up once with `tools/neon-setup.sh` (needs the `seekfolio-api` image,
  built with `docker build -t seekfolio-api .`, and `psql`). It runs the migrations,
  creates the two roles, grants them access, loads the demo jobs and writes the role
  passwords to `.env.neon` (git-ignored). Use the **owner** connection string with
  connection pooling off.
- The crawler is not on Render: in the `prod` profile `seekfolio.crawl.emergency.enabled`
  is `false`, so the on-demand crawl a user's fit rules would queue is dropped, and only
  the scheduled crawl adds jobs.
- **Release order when a release has a new migration.** The API's database login (`seekfolio_api`) cannot create
  tables, and the API applies pending migrations when it starts, so deploying first makes it fail to start.
  Do these in order: (1) apply the migration as the **owner** (start the API image once with the owner's
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`, as step 1 of
  `tools/neon-setup.sh` does); (2) run the grants for any new table (below, and in `tools/neon-setup.sh`, which
  lists writable tables by name, so a table missing from it fails at runtime); (3) set any new required
  variable on Render (for this release, `SEEKFOLIO_DATA_KEY`); (4) deploy Render; (5) upload the website.
  **Do not re-run `tools/neon-setup.sh` on a live database to do step 1**: it gives both roles new passwords
  (Render and the crawler would stop authenticating until updated) and loads the demo jobs again.
- On a Neon database that `tools/neon-setup.sh` set up **before** the `resumes` table (migration V14) and the
  `consents` table (V15) existed, run these once as the **owner**, after the API has applied the migrations:

  ```sql
  grant select, insert, update, delete on resumes to seekfolio_api;
  grant select, insert, update, delete on consents to seekfolio_api;
  ```

## Where things live

The examples below assume the repository is at **`~/code/seekfolio`** (clone it there).

```
~/code/seekfolio/                 <- repo root; run every `make` command here
├── .env                          <- your secrets, git-ignored, NOT in the repo (see section 5)
├── .env.example                  <- template for .env, tracked
├── Makefile                      <- check / verify / run / trust / hooks / clean
├── README.md
├── seekfolio-api/                <- the Java API; `./mvnw` and pom.xml live here
├── seekfolio-site/               <- the static site
├── seekfolio-prototype/          <- the Python prototype (server.py)
└── tools/                        <- pre-commit hook, truststore helper, fixture/golden scripts (Node)
```

**Unless a command says otherwise, run it from the repo root `~/code/seekfolio`.**
Every `make` target already handles changing into `seekfolio-api/` itself, so you
do not need to.

---

## 1. Prerequisites

Versions below were verified on **2026-12-19**. Newer versions are expected to
work; these are the ones the build is known good on.

| Tool | Verified | Needed for |
| --- | --- | --- |
| Java | 21.0.8 (LTS) | building and running the API |
| Maven | 3.10.3 | used once to generate `./mvnw`; the wrapper is used thereafter |
| Docker | 29.1.4 | the local development database and Testcontainers integration tests (`make verify`); developer machines only. `make crawl` against Neon does not need Docker |
| Node | 25.2.1 | frontend tests and fixture re-recording (`make record-fixtures`) |
| Caddy | 2.11.9 | same-origin reverse proxy for local development |
| cloudflared | 2026.12.2 | external testing only, via `dev.seekfolio.org` |
| git | 2.54.0 | version control |

```bash
# macOS (Homebrew)
brew install maven caddy cloudflared

# Java 21 LTS — install a JDK 21 distribution, then verify:
java -version        # expect: openjdk version "21.0.8"

# Docker — required for Testcontainers integration tests
# Install Docker Desktop (or colima) and make sure the daemon is running.
docker --version
```

Docker must be reachable on a socket that `docker info` answers over. Docker
Desktop, Rancher Desktop, Colima and Lima all qualify. `make verify` locates the
socket itself; see [section 3](#3-build-and-test).

Java 21 is a hard requirement, not a floor: the API targets release 21.

### Corporate networks that intercept TLS

If `./mvnw` fails with:

```
PKIX path building failed: unable to find valid certification path to requested target
```

your network is terminating TLS with its own certificate authority (Zscaler and
similar). `curl` works because it trusts the macOS System keychain; the JDK
ships its own trust store and does not consult the keychain.

First find the root your machine trusts for Maven Central:

```bash
openssl s_client -connect repo.maven.apache.org:443 -showcerts </dev/null 2>/dev/null \
  | grep -E '^ *[0-9]+ s:'
```

The last entry in that chain is the proxy's root CA. If the leaf is issued by a
public CA then your traffic is not intercepted and you can skip this. Otherwise
pass a distinctive part of the root's CN — it is specific to your network, so
there is deliberately no default:

```bash
cd ~/code/seekfolio
make trust PROXY_CA_CN="<part of the root CN>"
```

That builds `seekfolio-api/.mvn/truststore.jks` — a copy of the JDK trust anchors
plus the matching **CA** certificates from the System keychain (non-CA matches
are reported and skipped). It is git-ignored, being machine-specific, and every
`make` target picks it up automatically when present.

### Git hooks

```bash
cd ~/code/seekfolio
make hooks     # installs .git/hooks/pre-commit -> secret scan, then `make check`, before each commit
```

Git does not version-control `.git/hooks`, so the canonical copy lives in
`tools/pre-commit` and must be installed once per machine.

**Secret scan.** Before the tests, the hook runs `tools/secret-scan.sh` over the
lines being staged. It uses `gitleaks` when that is installed; otherwise it looks
for a non-empty `HUNTER_API_KEY` or `SEEKFOLIO_DB_PASSWORD`, any other `password`
assigned a literal, a private-key header and an AWS access key id, and it
refuses a staged `.env`. It never prints a matched value. Empty values and
placeholders (`<...>`, `${...}`, `your...`, `changeme`) are fine, and
`.env.example`, Markdown files, `seekfolio-api/src/test/` and the scanner's own files are not scanned. A
line that must contain a look-alike can end with `secret-scan:allow`. Nothing is
pushed anywhere, so no hosted scanner will ever see this repository: this hook is
the secret check. `make hooks-test` (also run by `make check`) proves the hook
refuses a staged secret and accepts a clean commit.

---

## System design (as built)

SeekFolio shows job postings (design, tech, sales and marketing roles, each family
switchable in configuration: see `seekfolio.ingest.families` in `seekfolio-api/README.md`) pulled from public company job
boards. Before this backend existed, the **browser itself** fanned out to 22
job-board APIs on every page load — fetching each board, parsing its HTML,
and guessing at pay, with no server in between. That pattern does not scale
past a handful of boards and puts every parsing bug in front of every user on
every load. The backend now does that fetching and parsing once, on a
schedule, and the browser makes one same-origin call: `GET /api/jobs`, which
answers `401 {"error":"unauthenticated"}` unless the visitor is signed in.

```
                      ┌──────────────────────────────────────┐
                      │       Source job boards (HTTP)       │
                      │ Greenhouse · Ashby · Lever · Workday │
                      └───────────────────┬──────────────────┘
                                          │ polite, allow-listed HTTPS
                                          │ (SSRF-checked, rate-limited)
                         ┌────────────────┴───────────────┐
                         │ CrawlRunner (every 6 hours)    │
                         │ → CrawlService → SourceAdapter │
                         │  → Normalizer → ClosureSweep   │
                         └────────────────┬───────────────┘
                                          │ JDBC
                        ┌─────────────────┴─────────────────┐
                        │            PostgreSQL             │
                        │           job, job_raw,           │
                        │ crawl_status, crawl_board_success │
                        └─────────────────┬─────────────────┘
                                          │ JDBC (read-only path)
                          ┌───────────────┴──────────────┐
                          │       JobApiController       │
                          │        GET /api/jobs         │
                          │ (cached, ETag, rate-limited) │
                          └───────────────┬──────────────┘
                                          │ same-origin, via Caddy
                     ┌────────────────────┴────────────────────┐
                     │               Caddy :8080               │
                     │ seekfolio-site/ (static) + /api/* proxy │
                     └────────────────────┬────────────────────┘
                                          │ HTTPS
                                     ┌────┴────┐
                                     │ Browser │
                                     └─────────┘
```

**Two independent paths through this system:**

- **The crawl path** (server-side, scheduled, off by default): every 6
  hours, run by an external scheduler as one `make crawl` (crawl mode;
  see "Scheduling the crawl" in section 4), staggered per
  board, `CrawlService` asks each configured `SourceAdapter` for its board's
  postings, skipping detail fetches for postings whose `source_updated_at`
  (or, for Workday, cached age) hasn't changed. Every HTTP request — list and
  detail — goes through `DefaultPoliteHttpClient`, which is the only way
  anything in this codebase reaches the network: host allow-list, public
  addresses only (private/loopback/link-local ranges rejected, redirects
  re-checked), rate limit, exponential backoff, a circuit breaker, and
  robots.txt. Each posting is normalized (`Normalizer`, a byte-for-byte port
  of what the old frontend's JavaScript did) and upserted by content hash, so
  an unchanged posting never triggers a write. `ClosureSweep` then closes
  postings a board has failed to show in its last three successful crawls —
  never on a crawl that failed outright, and never on a board that suddenly
  answers empty while it still has open postings stored (that's treated as a
  suspect source, not evidence every job vanished).
- **The read path** (user-facing, synchronous): a browser loads the static
  site from Caddy, which also proxies `/api/jobs` to the Spring Boot API on
  the same origin — the only reason the page's Content-Security-Policy can
  say `connect-src 'self'` and still work. `JobApiController` returns every
  open posting plus how the last crawl went, built from the store and kept in
  memory; the cached body is only rebuilt when the stored crawl's
  `fetchedAt` changes, with an ETag and `If-None-Match` so a browser that
  already has the current data gets a 304.

**Modules**, each with its own README:

| Module | Responsibility |
| --- | --- |
| [`design.seekfolio.ingest`](seekfolio-api/src/main/java/design/seekfolio/ingest/README.md) | Fetches, normalizes and stores job postings from source boards; the only module allowed to touch the network |
| [`design.seekfolio.jobs`](seekfolio-api/src/main/java/design/seekfolio/jobs/README.md) | The `Job` aggregate, its persistence, and the public read API |
| `design.seekfolio.accounts` | Sign-in (email link and Google), sessions, per-user saved state, saved searches, alert emails, account deletion and export. Reads `jobs` and `shared`; nothing depends on it |
| `design.seekfolio.contacts` | The Hunter.io verified-email proxy — ported, but disabled by configuration until the owner turns on paid lookups |

See [`seekfolio-api/README.md`](seekfolio-api/README.md) for the service-level
view: configuration, the full `/api/jobs` contract, and the security posture
in one place.

**Boards and demand.** Boards live in a database registry with tiers (hot, warm, cold) and learned history; a user whose confirmed fit rules match fewer than 5 stored jobs queues an **emergency crawl** that a separate `crawl-worker` process fulfils (the serving API never fetches a job board). See "Board registry, tiers and the emergency crawl" in [`seekfolio-api/README.md`](seekfolio-api/README.md).

**Accounts.** Sign-in is required
to read jobs. Alerts are triggered by an event, so `ingest` never depends on
`accounts`:

```
  crawl finishes (inside the crawl lock, after retention)
        │  shared.CrawlEvents → CrawlCompleted
        ▼
  accounts.AlertListener → AlertService → Mailer (console in dev, SMTP in prod)
        ▼
  accounts.PurgeListener → removes accounts deleted more than 7 days ago
```

Sessions, sign-in tokens, saved state, saved searches and the alert log live in
PostgreSQL. See "Accounts" in [`seekfolio-api/README.md`](seekfolio-api/README.md)
for cookies, lifetimes, environment variables, and privacy behavior.

**What is deliberately not built yet.** Billing, server-side match scoring,
outreach, and the signed-out login page, account menu and
alert settings screens (they wait for design approval). The browser still keeps
its own saved state until the import prompt exists.

Resume upload in onboarding (`.pdf` or `.docx`, up to 5 MB) is read in the browser by
`seekfolio-site/resume-parse.js` (pdf.js is vendored under `seekfolio-site/vendor/pdfjs/`).
The file is never uploaded or stored. Only its text lines are sent to your account (`PUT /api/me/state/resume`),
where they are kept until you delete them; signed-in browsers do not keep them in local storage.

---

## 2. Database setup

The API expects a PostgreSQL database. Flyway manages the schema and runs the
migrations on startup. For local development this section starts PostgreSQL in
Docker on your machine. The deployed system uses Neon instead (see
[Hosting overview](#hosting-overview)); the Docker container below is never part of it.

```bash
# Example: PostgreSQL via Docker. Runs from anywhere — no repo files involved.
docker run -d --name seekfolio-db \
  -v seekfolio-pgdata:/var/lib/postgresql/data \
  -e POSTGRES_DB=seekfolio \
  -e POSTGRES_USER=seekfolio \
  -e POSTGRES_PASSWORD=<choose-one> \
  -p 5432:5432 postgres:17
```

The `-v seekfolio-pgdata:...` flag keeps the data in a **named Docker volume**, so it
survives `docker rm -f seekfolio-db` (re-running the command above re-attaches it).
Without it Docker creates an anonymous volume that is easy to lose.

**A named volume still lives inside the Docker VM**, and a Rancher Desktop update can
recreate that VM and delete it (this happened on 2026-12-20). So keep dumps on the Mac's
own disk:

```bash
make db-backup              # writes db-backups/seekfolio-<time>.dump (git-ignored; newest 10 kept)
make db-restore             # recreates the container on seekfolio-pgdata if missing, loads the newest dump
make db-restore FILE=db-backups/x.dump FORCE=1   # a specific dump, overwriting a non-empty database
```

Set these to match whatever database you created. The application reads them as
environment variables; the defaults apply when a variable is unset and suit local
development only. Put the password in `./.env` at the repo root — see
[section 5](#5-secrets) for the exact path and how it is loaded.

| Variable | Default | Meaning |
| --- | --- | --- |
| `SEEKFOLIO_DB_HOST` | `localhost` | database host |
| `SEEKFOLIO_DB_PORT` | `5432` | database port |
| `SEEKFOLIO_DB_NAME` | `seekfolio` | database name |
| `SEEKFOLIO_DB_USER` | `seekfolio` | database user |
| `SEEKFOLIO_DB_PASSWORD` | *(empty)* | database password |

Integration tests do not use this database — Testcontainers starts a throwaway
PostgreSQL per run, which is why Docker must be running for `make verify`.

> **Recreate any local development database.** The `job_raw` table was added by
> editing `V1__job.sql` in place, because V1 had never run against real data.
> Flyway checksums V1, so a database created before this change refuses to start
> (checksum mismatch). Drop it and let Flyway rebuild it:
> `docker rm -f seekfolio-db` and run the `docker run` above again, or
> `DROP DATABASE seekfolio; CREATE DATABASE seekfolio;`. From here on, schema
> changes go in new `V<n>__*.sql` files (the crawl status table is `V2`), never
> into an applied one.

### Crawling

Nothing crawls by default: `seekfolio.ingest.schedule.enabled` is `false`, so
tests and local runs never reach the network. To crawl, run `make crawl`
(one crawl of every configured board, then exit; see section 4), or set
`seekfolio.ingest.schedule.enabled` to `true` to crawl in-app every 6 hours
(`seekfolio.ingest.schedule.interval`). Every outbound request goes through
`ingest.DefaultPoliteHttpClient`: https only, allow-listed hosts only (derived
from the configured boards; `api.hunter.io` only when `seekfolio.contacts.enabled`
is true), public addresses only, redirects re-checked on every hop, robots.txt
honoured, per-host rate limit, back-off and circuit breaker. Every limit lives in
`seekfolio.ingest.http.*` in `application.yml`.

---

## 3. Build and test

Both run **from the repo root**, `~/code/seekfolio`:

```bash
cd ~/code/seekfolio
make check     # unit tests and the hook tests — fast, no Docker needed, no secrets loaded
make verify    # full build and all tests, including Testcontainers (Docker must be running)
make audit     # known-vulnerability scan of the dependencies (network; not part of check or verify)
```

**Dependency audit (`make audit`).** Runs OWASP dependency-check
(`mvn -Psecurity verify`) and fails on any finding scored CVSS 7.0 or higher. It
is a separate target and a Maven profile on purpose: it downloads the National
Vulnerability Database feed, which takes many minutes the first time, is
rate-limited without an API key, and needs the network, so putting it in
`make verify` would make every build slow and flaky and impossible offline. Run it
now and then and before a release. A free key from nvd.nist.gov makes it much
faster: put `NVD_API_KEY='...'` in `.env` (single-quoted, like the other values;
`make audit` loads `.env`). On a TLS-intercepting network run `make trust` first,
as for any Maven download. Reports land in `seekfolio-api/target/`.

**What the tests cover, in layers.** Unit tests (`make check`) cover the
normalizer, salary and country parsing, each source adapter against recorded
payloads, the HTTP client's security rules and the API contract. The integration
tests (`make verify`) run against a real PostgreSQL started by Testcontainers:
the repository's upsert and closure rules, the closure sweep, the SQL-injection
and log-hygiene checks, and `CrawlToApiIT`, the end-to-end test. `CrawlToApiIT`
starts the real application with only the outbound HTTP to the job boards
stubbed, runs real crawls, and reads the result back through `GET /api/jobs`. It
proves that crawled jobs are served, that a posting missing from three crawls
disappears, and that a failing board is reported in `failedSources` while the
other boards still serve. A test class that shares one database across its tests
must clear `crawl_board_success` as well as `job` in its `@BeforeEach`; a row left
over from another test once caused a false closure.

**Docker socket for `make verify`.** Testcontainers does not read Docker CLI
contexts. It uses `DOCKER_HOST`, else `/var/run/docker.sock`, which Rancher
Desktop, Colima and Lima do not create, so `docker ps` can work while the
integration tests fail with "Could not find a valid Docker environment".
`make verify` therefore runs `tools/docker-env.sh` first. It tries these
sockets in order and takes the first that exists and answers `docker info`:

1. `$DOCKER_HOST`, if set
2. `/var/run/docker.sock`
3. `~/.rd/docker.sock` (Rancher Desktop)
4. `~/.docker/run/docker.sock` (Docker Desktop)
5. `~/.colima/default/docker.sock` (Colima)
6. `~/.lima/docker/sock/docker.sock` (Lima)

It then exports `DOCKER_HOST` set to that socket, and
`TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`, the socket's path
inside the runtime's VM, which the Ryuk reaper container must bind-mount. If no
candidate works, `make verify` stops before Maven and lists every candidate it
tried. Only `verify` does this; `check` and `run` never touch Docker. To use a
socket not on the list, set `DOCKER_HOST` yourself:
`DOCKER_HOST=unix:///path/to/docker.sock make verify`.

`make check` is what the pre-commit hook runs, which is why it deliberately does
**not** load `./.env` — see [section 5](#5-secrets). `make verify` is the gate
before calling a task done.

The targets change into `seekfolio-api/` themselves and invoke `./mvnw` there, so
there is no need to `cd` into it. Running `./mvnw` directly from
`~/code/seekfolio/seekfolio-api` never loads `./.env` either; only `make run` and
`make verify` do.

After renaming or moving anything under `src/main/resources` or
`src/test/resources`, run `make clean` first: a stale file left in
`seekfolio-api/target/test-classes` can shadow the real configuration and make a
broken build look green.

### Dependency versions

Versions are pinned explicitly in `seekfolio-api/pom.xml` rather than floating.
Most are the latest stable release. Two are held back deliberately:

- **Flyway is pinned to 11.7.2, not the latest 13.x.** Spring Boot 3.5.16 manages
  and is tested against Flyway 11.7.2. Flyway 13 is two major versions ahead of
  what this Boot line supports, and a mismatch there surfaces as migration-API
  breakage rather than a clean build failure. Revisit this when the project moves
  to a Boot line whose BOM manages Flyway 13.
- **`flyway-database-postgresql` is a required companion**, not an optional
  extra: Flyway moved PostgreSQL support into a separate module at version 10, so
  `flyway-core` alone cannot migrate this database.

Testcontainers 1.21.4 happens to be both the BOM's version and the latest stable.
`wiremock-standalone` is pinned to 3.13.3, the latest release that is not a beta.

jsoup 1.24.1 (the latest 1.x) parses posting HTML to plain text in
`ingest/HtmlToText`. It is pinned exactly; the Spring Boot BOM does not manage it.

---

### Finding and checking company boards

Two other commands fill the board registry from the database side, both refusing without `LIVE_CRAWL=yes`
and reporting counts only: `make import-boards FILE=seed.txt` (one company per line, optional
`| greenhouse:token`, `| lever:token`, `| ashby:token` or `| workday:host/tenant/site` hints after a `|`;
`#` comments) and `make probe-boards` (every company already in the registry, at the providers it is
not yet on). Each company gets one request per provider to that provider's own host; a hit is added as
`NEW`, a company on none of them is skipped for 30 days (`board_probe_miss`), and a `DO_NOT_COLLECT`
company is never probed. Workday is tried only from an explicit address. The older candidate-list tool follows.

`make probe-candidates` reads `tools/board-candidates.txt` (one company per line, `#`
comments allowed) and, for each name, guesses up to three board tokens, then asks
Greenhouse, Ashby and Lever whether a board exists and how many roles are open
(`design` counts titles the crawler's design rule would keep). The report is printed
as a markdown table and saved to `tools/out/probe-report.md` (git-ignored).
`make probe-candidates ARGS=--existing` instead checks the boards already configured in
`application.yml`, so you can see which current tokens still work (Workday boards are
listed as "workday: not probed").

This makes **real, read-only requests** to the three provider hosts, at most one per
second, so 50 companies take several minutes. Tokens are guesses until the probe
confirms them: a 404 means "no such board", while 429, 5xx, timeouts and redirects are
reported as `ERROR`, never as "not found". It is not part of `make check` or `make verify`.

## Fixtures and goldens

The ingestion tests compare the Java normalizer with the output of the JavaScript
it replaces. `seekfolio-api/src/test/resources/fixtures/raw/` holds recorded
job-board payloads (plus hand-written edge cases, each named for the case it
covers); `fixtures/golden/` holds what the original browser code
(`SOURCES` in `seekfolio-site/live.js`, as it was on 2026-12-19) produced for them. Both are
committed and are the reference the Java normalizer must keep matching. The tool that
generated the goldens, `tools/capture-goldens.mjs`, was **retired** (it ran code that has
since been removed from `live.js`); the goldens stay valid, and a deliberate behavior change
means editing the affected golden files by hand in the same commit as the change.

`make record-fixtures` re-records the real
payloads from the job boards (a handful of sequential requests; rarely needed).

On a TLS-intercepting network Node, like the JDK, may not trust the proxy and fail
with `unable to get local issuer certificate`. Give it the proxy root the same way
`make trust` finds it (see
[Corporate networks that intercept TLS](#corporate-networks-that-intercept-tls)):
`make record-fixtures PROXY_CA_CN="<part of the root CN>"` exports that
certificate to the git-ignored `tools/proxy-ca.pem` and passes it as
`NODE_EXTRA_CA_CERTS`. Never disable certificate verification
(`NODE_TLS_REJECT_UNAUTHORIZED=0` or similar).

---

## 4. Running locally

What runs on your Mac, and on which ports:

```
┌────────────────────────────────────────────────────────────────────────────────┐
│ Browser ── http://localhost:8080 ──►  Caddy :8080                              │
│                                         │                                      │
│                      ┌──────────────────┴───────────────┐                      │
│               path  /  and files                     path  /api/*              │
│                      ▼                                  ▼                      │
│         seekfolio-site/ (on disk)        Spring Boot API :8081   (make run)    │
│                                                         │ JDBC                 │
│                                                         ▼                      │
│   ┌─ Docker VM (Rancher Desktop) ──────────────────────────────────────────┐   │
│   │ container seekfolio-db: PostgreSQL 17, published on 127.0.0.1:5433     │   │
│   │ named volume seekfolio-pgdata (inside the VM's disk)                   │   │
│   └────────────────────────────────────────────────────────────────────────┘   │
│                                                         ▲                      │
│ make crawl (one run, then exits) ── writes jobs ────────┘                      │
│    │ HTTPS through the polite client                                           │
│    ▼                                                                           │
│ the public job boards: Greenhouse, Ashby, Lever, Workday                       │
│ (only the crawl ever calls them)                                               │
│                                                                                │
│ make db-backup ──►  db-backups/*.dump   (Mac's own disk, git-ignored)          │
└────────────────────────────────────────────────────────────────────────────────┘
```

| Piece | Port | How it starts | What it does |
| --- | --- | --- | --- |
| Caddy | `:8080` | `caddy run` (repo root, reads `./Caddyfile`) | the only address the browser uses: serves `seekfolio-site/` at `/` and proxies `/api/*` to the API |
| Spring Boot API | `:8081` | `make run` | serves `GET /api/jobs` (and the disabled `/api/hunter`), both for signed-in users only (401 without a session; the Caddyfile is unchanged and forwards the cookie); reads the database; never contacts job boards |
| PostgreSQL | `127.0.0.1:5433` | `docker run` in section 2 (container `seekfolio-db`) | stores jobs; data lives in the named volume `seekfolio-pgdata` inside the Docker VM |
| Crawl | none | `make crawl`, on demand only | one run: fetches every configured board, writes jobs, exits |

Start the API and Caddy, each in its own terminal, with the database container running:

```bash
# Terminal 1 — the API, from the repo root
cd ~/code/seekfolio && make run

# Terminal 2 — same-origin reverse proxy, from the repo root (reads ./Caddyfile)
cd ~/code/seekfolio && caddy run
```

Then open `http://localhost:8080`. Caddy listens on `:8080`, serves `seekfolio-site/`
at `/` and reverse-proxies `/api/*` to `localhost:8081`. The CSP's
`connect-src 'self'` means the browser must see the API as same-origin; that only
happens through Caddy, so do not serve the site with a separate static server on
`:8080`.

`./Caddyfile` also sets every header in `seekfolio-site/_headers` (CSP, HSTS,
`X-Content-Type-Options`, `Referrer-Policy`, `Permissions-Policy`, COOP,
`X-Frame-Options`) itself, because `_headers` is a Cloudflare Pages feature that
a plain static server ignores entirely — without it, a local or tunnelled run
would carry none of the deployed security posture except the `<meta>` CSP in
`index.html`. Verify they land:

```bash
curl -sI http://localhost:8080/ | grep -iE 'content-security|strict-transport|x-frame'
```

### Scheduling the crawl

```bash
make crawl LIVE_CRAWL=yes   # one crawl of every configured board, then exit; loads ./.env
```

**`make crawl` contacts the real job boards, so it refuses to run unless you pass `LIVE_CRAWL=yes`** (a guard against crawling by accident; tests never need it, they use fixtures and local mock servers).

`make crawl` starts the application in crawl mode (`seekfolio.mode=crawl`,
default `serve`): no web server, no in-app timer, one `CrawlService.crawlAll()`
and then the JVM exits. The exit code is `0` when the crawl ran, **including
when some boards failed** (those are normal and recorded in `crawl_status`),
and non-zero only when the crawl could not run at all, for example the
database is unreachable. It reaches the real job boards, so it is not part of
`make check` or `make verify`.

Only one crawl runs at a time. Every crawl, from `make crawl` or from the
in-app timer, first takes a PostgreSQL advisory lock; if another crawl holds
it, the run logs `crawl already running` and exits `0` without crawling. The
lock belongs to the database connection, so a crashed crawl never leaves it
stuck.

The crawl is meant to be run by an external scheduler every 6 hours, not by an
always-on application. One example on macOS is a launchd agent. Save this as
`~/Library/LaunchAgents/org.seekfolio.crawl.plist` (adjust the repository
path) and load it with `launchctl load ~/Library/LaunchAgents/org.seekfolio.crawl.plist`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>org.seekfolio.crawl</string>
  <key>WorkingDirectory</key><string>/Users/YOU/code/seekfolio</string>
  <key>ProgramArguments</key>
  <array><string>/usr/bin/make</string><string>crawl</string></array>
  <key>StartInterval</key><integer>21600</integer>
  <key>StandardOutPath</key><string>/tmp/seekfolio-crawl.log</string>
  <key>StandardErrorPath</key><string>/tmp/seekfolio-crawl.log</string>
</dict>
</plist>
```

`StartInterval` is in seconds (21600 = 6 hours). launchd agents run with a
minimal `PATH`; if `make` or `java` is not found, add an `EnvironmentVariables`
entry with a `PATH` that includes your JDK. The cron equivalent is
`0 */6 * * * cd /Users/YOU/code/seekfolio && make crawl LIVE_CRAWL=yes >> /tmp/seekfolio-crawl.log 2>&1`.
These are examples only: nothing in this repository installs them, and
nothing has been installed on this machine.

A hosted scheduler can run the same command instead of a laptop: the application
image started with `SEEKFOLIO_MODE=crawl`, the database settings below, and a
non-zero exit code treated as a failed run.

### Crawling the hosted database (Neon)

The deployed API on Render never crawls. Jobs reach Neon only when a crawl runs
against it, from any machine that can reach Neon. Docker is not needed for this.

1. Install `git`, `make` and Java 21, and clone the repository from GitHub.
2. Get the `seekfolio_crawl` password. `tools/neon-setup.sh` wrote it to `.env.neon`
   on the machine where it ran; if that file is gone, set a new one in Neon's SQL
   editor with `alter role seekfolio_crawl password '<new password>';`.
3. Create `.env` at the repository root (single-quote every value, see section 5):

   ```bash
   SPRING_DATASOURCE_URL='jdbc:postgresql://<neon-host>/<database>?sslmode=require'
   SPRING_DATASOURCE_USERNAME='seekfolio_crawl'
   SPRING_DATASOURCE_PASSWORD='<crawl role password>'
   ```

   Use Neon's direct host (no `-pooler` in the name): the crawl lock belongs to a
   database connection, which a transaction pooler does not keep. The app does not
   read `SEEKFOLIO_CRAWL_DB_*` from `.env.neon`; copy the values into the variables above.
4. Run one crawl: `make crawl LIVE_CRAWL=yes`. It contacts the real job boards.
5. Check it worked: `select count(*), max(last_seen_at) from job;` in Neon's SQL
   editor, and `crawl_status` for any boards that failed.
6. Repeat every 6 hours with an external scheduler (the launchd and cron examples
   above, or any always-on machine). A laptop that is asleep does not crawl. The
   `seekfolio_crawl` role cannot create tables, so migrations must already be applied.

Never put the crawl role's credentials on Render.

For external testing, a `cloudflared` named tunnel points at Caddy and serves
`dev.seekfolio.org` from a developer laptop. This is separate from the hosted
setup in [Hosting overview](#hosting-overview).

```bash
# One-time: authenticate and create the named tunnel
cloudflared tunnel login
cloudflared tunnel create seekfolio-dev

# ~/.cloudflared/config.yml
tunnel: seekfolio-dev
credentials-file: /Users/<you>/.cloudflared/<tunnel-id>.json
ingress:
  - hostname: dev.seekfolio.org
    service: http://localhost:8080
  - service: http_status:404

# Point the DNS record at the tunnel, then run it (with Caddy already up)
cloudflared tunnel route dns seekfolio-dev dev.seekfolio.org
cloudflared tunnel run seekfolio-dev
```

Same verification, against the tunnelled hostname instead of localhost:

```bash
curl -sI https://dev.seekfolio.org/ | grep -iE 'content-security|strict-transport|x-frame'
```

---

## 5. Secrets

### Where the `.env` file goes

**One file, at the repository root: `~/code/seekfolio/.env`** — that is `./.env`
relative to the repo. Not in `seekfolio-api/`, not in `seekfolio-prototype/`.

Create it from the tracked template, from the repo root:

```bash
cd ~/code/seekfolio
cp .env.example .env
$EDITOR .env
```

That single file serves **both** halves of the project, which is worth spelling
out because the two find it by different means:

| Component | How it finds `.env` |
| --- | --- |
| Java API | the `Makefile` sources `./.env` and exports it before running Maven, for `make run` and `make verify` (see [below](#how-env-reaches-the-application)) |
| Python prototype | `seekfolio-prototype/server.py` reads `../.env` relative to its own location, which resolves to the repo root — the same file |

The prototype checks the `HUNTER_API_KEY` environment variable first and falls
back to reading that file, so either route works for it.

> **Moving from an older checkout?** A `.env` that lived somewhere else before
> this repository was moved to `~/code/seekfolio` is **not** picked up
> automatically — nothing searches parent directories or previous locations. Copy
> it to `~/code/seekfolio/.env`, or recreate it from `.env.example`. If the API
> fails to authenticate against PostgreSQL, or Hunter lookups return `no_key`,
> a missing or misplaced `.env` is the first thing to check.

**`.env` is git-ignored and must never be committed.** `.gitignore` covers
`.env` and `.env.*` (with `.env.example` deliberately re-included). Verify before
any commit, from the repo root:

```bash
cd ~/code/seekfolio
git status --porcelain | grep '\.env'     # only .env.example may appear
```

Variables that belong in `.env` (never in `application.yml`, never in a commit):

| Variable | Purpose |
| --- | --- |
| `HUNTER_API_KEY` | Hunter.io verified-email lookup. Ships **disabled by configuration** — no credit is spent by the current slice. |
| `SEEKFOLIO_DB_PASSWORD` | local database password |
| `SEEKFOLIO_DATA_KEY` | key for the stored profile and resume text; optional locally (a development key is used), required in production. See [Hosting overview](#hosting-overview) |

### Single-quote every value

**Write every value in single quotes.** The two readers parse this file
differently: `make` **sources it as shell**, while `server.py` reads it
**literally, line by line**, stripping one layer of surrounding quotes. Single
quotes are the one form both agree on.

```bash
# Correct — reaches both readers verbatim, special characters and all
SEEKFOLIO_DB_PASSWORD='pa$$w0rd&x;y #z'
HUNTER_API_KEY='abc123def456'
```

```bash
# Wrong — the shell mangles or executes these
SEEKFOLIO_DB_PASSWORD=pa$$w0rd      # $$ expands to a process ID
SEEKFOLIO_DB_PASSWORD=a b           # tries to run `b` as a command
SEEKFOLIO_DB_PASSWORD=x#y           # everything from # is dropped as a comment
SEEKFOLIO_DB_PASSWORD=secret(v)     # shell syntax error
```

The dangerous case is the silent one. A `$` is the easiest way to hit it: an
unquoted `pa$$w0rd` becomes `pa<pid>w0rd`, so the application authenticates with
the wrong password and reports nothing more specific than an ordinary
authentication failure.

> **A malformed value can print your secret.** When the shell cannot parse a
> line it echoes that whole line to stderr, value included:
>
> ```
> .env: line 1: syntax error near unexpected token `('
> .env: line 1: `SEEKFOLIO_DB_PASSWORD=secret(value)here'
> ```
>
> That can land in a terminal, a scrollback buffer or a log. If it happens,
> treat the secret as exposed and rotate it.

### One line per variable

**Edit the existing line in your `.env`; never append a second line for the same
variable.** The two readers resolve duplicates in opposite directions — the shell
keeps the **last** assignment, `server.py` returns the **first** it finds:

```bash
HUNTER_API_KEY='first'
HUNTER_API_KEY='second'
# make / the Java API see 'second'; server.py sees 'first'
```

Because `.env.example` ships placeholder lines such as `HUNTER_API_KEY=''`,
appending your real value below one of them leaves the prototype reading the
empty placeholder while the API reads your value — with no error from either.

### How `.env` reaches the application

Neither Spring Boot nor `make` reads a `.env` file by itself, and no dotenv
dependency is used. Instead the `Makefile` sources `./.env` and exports it
(`set -a; . ./.env; set +a`) before invoking Maven. That applies to **`make run`
and `make verify`** — those see the variables as real environment variables, which
is how `application.yml` resolves `${SEEKFOLIO_DB_PASSWORD}`.

**`make check` deliberately does not load `.env`.** Unit tests need no
credentials, and the pre-commit hook runs `make check` on every commit — loading
secrets there would put real credentials into the test JVM's environment every
time you commit. They stay out of that path on purpose. If you add a test that
needs a database, it belongs in `make verify` as an integration test (`*IT`),
which gets its database from Testcontainers rather than from `.env`.

Two further consequences:

- A missing `.env` is fine — `run` and `verify` fall back to the defaults in
  [section 2](#2-database-setup).
- Running `./mvnw` directly from `~/code/seekfolio/seekfolio-api`, bypassing
  `make`, does **not** load `.env`. Either go through `make` from the repo root,
  or export the variables into your own shell.

If a secret is ever committed, treat it as compromised and rotate it — removing
it in a later commit does not remove it from history.

---

## 6. Source control and CI

The repository is hosted on GitHub. There is no hosted CI workflow in it yet, so
verification still runs on a developer machine through `make check` and
`make verify` before pushing. The Neon database is the system of record for jobs
and accounts; back up the local development database with `make db-backup`.
Nothing under `docs/deployment/` is committed (it is git-ignored), so copy it
separately to any machine that needs the deployment runbooks.

`portfolio-video/` holds large marketing and walkthrough `.mp4` files (~167 MB).
These are deliberately **excluded from git** — they are build-free binary
artifacts that would be permanently embedded in history and are not source. They
remain on disk, untracked. If they need versioning later, use git-lfs or keep
them outside the repository.
