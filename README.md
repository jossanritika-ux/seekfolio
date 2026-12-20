# SeekFolio

Job search for designers. A static site (`seekfolio-site/`) backed by a Java
ingestion and search API (`seekfolio-api/`).

This repository is **intentionally local-only**: no git remote, no push, no
hosted CI. See [Repository is local-only](#repository-is-local-only).

---

## 1. Prerequisites

Versions below were verified on **2026-12-19**. Newer versions are expected to
work; these are the ones the build is known good on.

| Tool | Verified | Needed for |
| --- | --- | --- |
| Java | 21.0.8 (LTS) | building and running the API |
| Maven | 3.10.3 | used once to generate `./mvnw`; the wrapper is used thereafter |
| Docker | 29.1.4 | Testcontainers integration tests (`make verify`) |
| Node | 25.2.1 | golden fixture capture (Task 4) |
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

Java 21 is a hard requirement, not a floor: the API targets release 21.

### Corporate networks that intercept TLS

If `./mvnw` fails with:

```
PKIX path building failed: unable to find valid certification path to requested target
```

your network is terminating TLS with its own certificate authority (Zscaler and
similar). `curl` works because it trusts the macOS System keychain; the JDK
ships its own trust store and does not consult the keychain. Fix it once:

```bash
make trust
```

That builds `seekfolio-api/.mvn/truststore.jks` — a copy of the JDK trust
anchors plus the interception root found in the System keychain. It is
git-ignored (machine-specific) and every `make` target picks it up
automatically when present. On a normal network you do not need this.

### Git hooks

```bash
make hooks     # installs .git/hooks/pre-commit -> runs `make check` before each commit
```

Git does not version-control `.git/hooks`, so the canonical copy lives in
`tools/pre-commit` and must be installed once per machine.

---

## 2. Database setup

The API expects a local PostgreSQL database. Flyway manages the schema and runs
the migrations on startup.

```bash
# Example: PostgreSQL via Docker
docker run -d --name seekfolio-db \
  -e POSTGRES_DB=seekfolio \
  -e POSTGRES_USER=seekfolio \
  -e POSTGRES_PASSWORD=<choose-one> \
  -p 5432:5432 postgres:17
```

The application reads these environment variables (defaults in parentheses are
used when the variable is unset, which suits local development only):

| Variable | Default | Meaning |
| --- | --- | --- |
| `SEEKFOLIO_DB_HOST` | `localhost` | database host |
| `SEEKFOLIO_DB_PORT` | `5432` | database port |
| `SEEKFOLIO_DB_NAME` | `seekfolio` | database name |
| `SEEKFOLIO_DB_USER` | `seekfolio` | database user |
| `SEEKFOLIO_DB_PASSWORD` | *(empty)* | database password |

Integration tests do not use this database — Testcontainers starts a throwaway
PostgreSQL per run, which is why Docker must be running for `make verify`.

---

## 3. Build and test

```bash
make check     # unit tests only — fast, no Docker needed
make verify    # full build and all tests, including Testcontainers (Docker must be running)
```

`make check` is what the pre-commit hook runs. `make verify` is the gate before
calling a task done.

---

## 4. Running locally

```bash
make run                     # API on http://localhost:8081
```

The static site is served separately, and Caddy puts both behind one origin so
the browser makes same-origin requests to the API:

```bash
# Terminal 1 — the API
make run

# Terminal 2 — the static site (from the repo root)
cd seekfolio-site && python3 -m http.server 8080

# Terminal 3 — same-origin reverse proxy
caddy run
```

For external testing, a `cloudflared` named tunnel points at Caddy and serves
`dev.seekfolio.org` from this laptop. The apex `seekfolio.org` is deliberately
left free for a future real deployment. Nothing is deployed to a host.

---

## 5. Secrets

**`.env` is git-ignored and must never be committed.** `.gitignore` covers
`.env` and `.env.*`; verify before any commit with:

```bash
git status --porcelain | grep '\.env'     # must print nothing
```

Variables that belong in `.env` (never in `application.yml`, never in a commit):

| Variable | Purpose |
| --- | --- |
| `HUNTER_API_KEY` | Hunter.io verified-email lookup. Ships **disabled by configuration** — no credit is spent by the current slice. |
| `SEEKFOLIO_DB_PASSWORD` | local database password |

If a secret is ever committed, treat it as compromised and rotate it — removing
it in a later commit does not remove it from history.

---

## 6. Repository is local-only

This repository has **no remote, no push target and no hosted CI**, by owner
directive. All verification runs on this machine through `make check` and
`make verify`. Do not add a remote.

One consequence worth stating: there is no off-machine backup. The working tree
in `~/code/seekfolio` and its `.git` directory are the only copies.

`portfolio-video/` holds large marketing and walkthrough `.mp4` files (~167 MB).
These are deliberately **excluded from git** — they are build-free binary
artifacts that would be permanently embedded in history and are not source. They
remain on disk, untracked. If they need versioning later, use git-lfs or keep
them outside the repository.
