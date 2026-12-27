# Infrastructure setup — instructions for whoever provisions the hosting

Hand this whole file to the person or agent doing the infra work. It is self-contained: it assumes no
knowledge of the conversations behind it. Read `free-tier-runbook.md` beside it for the reasoning.

**The goal:** put SeekFolio online as a **free** portfolio demo — one person's project, roughly 100 visitors a
day, slow responses acceptable, **no credit card on file anywhere**.

## 0. Three things to settle before touching a console

1. **How the code reaches Render.** Render's free tier deploys from a connected Git repository (GitHub, GitLab
   or Bitbucket), or from a container image in a registry — it cannot take an uploaded folder. The owner has
   decided on **GitHub, under the `pygaganthon` account**; public or private is section 9 item 2. Connect that
   repository to Render and let it build the `Dockerfile` (item 2 below).

   Two cautions, both verified on 2026-12-26:
   - **Push with git; never upload the working folder.** `.gitignore` keeps real secrets out of the repository,
     but the working directory contains `.env` (a live API key and database password),
     `seekfolio-api/.mvn/truststore.jks`, and `db-backups/` (real database dumps with real email addresses). A
     `git push` publishes none of them; a zip or a drag-and-drop upload publishes all of them. To hand over
     files instead, use a clean `git clone` of the repository, not the working copy.
   - **The git history has been scanned and is clean** — all 169 commits, for both sensitive filenames and
     assigned secret values. The only matches are a documentation example in the README
     (`HUNTER_API_KEY='abc123def456'`) and a test constant (`SEEKFOLIO_DB_PASSWORD=testpassword`). So a public
     repository is safe. Re-scan before publishing if more commits have been added since.
2. **The image.** Render has no native Java runtime, so the API ships as a container. `Dockerfile` at the
   repository root builds it: a Maven/JDK 21 stage that runs the repository's own `./mvnw` with
   `-DskipTests -DskipITs`, then a Temurin 21 JRE stage that runs the Spring Boot jar as an unprivileged
   user (uid 10001). 361 MB. Build and smoke-test it from the **repository root**, so that
   `.dockerignore` applies:

   ```
   docker build -t seekfolio-api .
   docker run --rm --memory 512m seekfolio-api     # no database reachable: it must get as far as Flyway and
                                                   # fail with "Connection to localhost:5432 refused".
                                                   # Anything earlier is a packaging problem.
   ```

   On Render, choose **Docker** as the runtime, root directory `.`, Dockerfile path `./Dockerfile`. The
   build needs outbound network to `repo.maven.apache.org` — the Maven wrapper downloads Maven itself, then
   Maven resolves the dependencies — and Render's builder has it. A laptop behind a TLS-intercepting proxy
   does not, so the build accepts the proxy's CA as an **optional** build secret:
   `docker build --secret id=proxy_ca,src=tools/proxy-ca.pem .` (the same certificate `make trust` uses).
   It is mounted into the build stage only and never reaches the image.

   The image sets **nothing** application-specific: no `SPRING_PROFILES_ACTIVE`, no `SEEKFOLIO_*`, no
   secret, no `PORT`, no bind address. All of that is the environment in section 3, so the
   `application-prod.yml` defaults stay correct for the VPS case. Its one default is `JAVA_TOOL_OPTIONS`,
   set to the heap values in section 3; a value set on Render replaces it outright, so Render still wins.
   `EXPOSE 8081` is informational — the port actually bound comes from `PORT`.
   `seekfolio-api/.mvn/truststore.jks` is git-ignored and excluded by `.dockerignore`: the build never
   needs it and the image must never contain one. Tests are deliberately not run during the build, because
   the integration tests need a Docker daemon the builder does not have — run `make check` and
   `make verify` on the laptop instead.
3. **The database URL has no TLS parameter.** `application.yml` builds
   `jdbc:postgresql://${SEEKFOLIO_DB_HOST}:${SEEKFOLIO_DB_PORT}/${SEEKFOLIO_DB_NAME}` with no `sslmode`, and
   Neon refuses plaintext connections. Do **not** work around it by smuggling a query string into the database
   name. Set the whole URL instead, with the environment variable `SPRING_DATASOURCE_URL`, which Spring Boot
   uses in preference to the file:
   `jdbc:postgresql://<neon-host>/<db>?sslmode=require`

## 1. The shape

```
seekfolio.org  (DNS at Porkbun)
  └── Cloudflare Pages ............ the static site: everything in seekfolio-site/
        └── /api/*  Pages Function . reverse-proxy to Render (see section 4 — read it carefully)
              └── Render web service ... the Spring Boot API, free plan
                    └── Neon Postgres ... free plan, no card
```

Nothing else is deployed. **No crawler of any kind runs in production** — no scheduled crawl, no emergency
crawl, no `LIVE_CRAWL` anywhere, no cron job. The job postings are fictional and loaded once from a SQL file.

## 2. Accounts to create

| Service | Plan | Card? |
| --- | --- | --- |
| Neon | Free | No card required. Permanent, never paused for inactivity |
| Cloudflare | Free | Verify at signup |
| Render | Free | Verify at signup. **Do not create a Render Postgres** — its free database is deleted ~44 days after creation |
| A mail provider | Free | Brevo's free tier (300/day) fits better than Resend's (3,000/month) |

Report back if Render or Cloudflare demands a card — the owner's constraint is no card on file, and that would
change the plan.

## 3. Render web service

Build the API from `seekfolio-api/` (Maven, Java 21, Spring Boot 3.5.16). Set these environment variables:

| Variable | Value | Notes |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` | Four start-up guards refuse to boot if anything below is missing — that is intentional |
| `SEEKFOLIO_BIND_ADDRESS` | `0.0.0.0` | Without this the app binds loopback only and Render's health check fails |
| `PORT` | *(set by Render)* | The app already reads it |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://<neon-host>/<db>?sslmode=require` | See section 0.3 |
| `SEEKFOLIO_DB_USER` / `SEEKFOLIO_DB_PASSWORD` | from Neon | The `seekfolio_api` role from section 5 |
| `SEEKFOLIO_PUBLIC_BASE_URL` | `https://seekfolio.org` | Must be https or start-up fails |
| `SEEKFOLIO_API_CORS_ORIGIN` | `https://seekfolio.org` | Must be https or start-up fails |
| `SEEKFOLIO_UNSUBSCRIBE_SECRET` | 32+ random characters (`openssl rand -base64 48`) | Signs unsubscribe links |
| `SEEKFOLIO_MAIL_HOST` / `_PORT` / `_USERNAME` / `_PASSWORD` / `_FROM` | from the mail provider | Start-up fails if any is empty |
| `SEEKFOLIO_CRAWL_EMERGENCY_ENABLED` | `false` | No crawler is hosted. Already the `prod` default, so this is belt and braces — do not set it to `true` |
| `SEEKFOLIO_API_CLIENT_ADDRESS_HEADER` | `X-Seekfolio-Client-Address` | See section 4 |
| `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` | a long random string | See section 4. **Secret** — Render env var only |
| `JAVA_TOOL_OPTIONS` | `-Xmx300m -XX:MaxMetaspaceSize=128m -XX:+UseSerialGC` | 512 MB container; without a heap ceiling it gets killed |
| `SEEKFOLIO_GOOGLE_CLIENT_ID` / `_SECRET` | optional | Omit both and Google sign-in answers 404; email sign-in still works. Redirect URL to register with Google: `https://seekfolio.org/api/auth/google/callback` |

Do **not** set `SEEKFOLIO_MODE` (it defaults to `serve`), and never set it to `crawl` or `crawl-worker`.
Do **not** enable `seekfolio.contacts.enabled` — that is a recruiter-email lookup and must stay off.

**Leave Render's "Health Check Path" blank.** The app has no health endpoint: Spring Boot Actuator is
deliberately not a dependency, and no controller answers `/`, so any path you set would return 404 and
Render would mark every deploy unhealthy and roll it back. With the field blank Render only checks that
the process is listening on `PORT`, which is what `SEEKFOLIO_BIND_ADDRESS=0.0.0.0` makes possible. If you
decide a real health check is wanted, say so rather than adding one — it is a code change, not a setting.

## 4. The Pages Function — read this before writing it

The Function proxies `/api/*` to the Render service so the browser only ever talks to `seekfolio.org`. This is
required, not cosmetic: the session cookie is `__Host-session` with `SameSite=Lax`, so it is only sent to the
origin that set it. A cross-origin API breaks sign-in.

Two rules, and the first one is a real trap:

1. **`delete` then `set` both headers — never `append`, never copy the incoming headers wholesale.**
   The Function must send the visitor's real address in `X-Seekfolio-Client-Address` and the shared secret in
   `X-Seekfolio-Proxy-Secret`. A visitor can send those same headers to Cloudflare. If the Function appends,
   the request arrives with two values and the app reads the **first** — the visitor's. That would let any
   visitor choose their own rate-limit key, and pin another user into a throttled bucket. Deleting both
   headers from the incoming request and then setting them closes it.
   The visitor's true address is in Cloudflare's `CF-Connecting-IP`.
2. **The secret must be a Cloudflare *secret* binding**, matching `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` on
   Render exactly. Do not put it in `wrangler.toml` under `[vars]` or anywhere that ships to the browser — it
   would be public, and anyone could then forge the address header.

Why it matters: the API's rate limiter and its sign-in limits are keyed on the client address. Behind two
proxies, the usual `X-Forwarded-For` trick fails, because the last hop is Cloudflare rather than the visitor —
every visitor would collapse onto one key and the limiter would become a shared 20-requests-per-minute budget
for the whole user base.

## 5. Neon database

1. Create the project in a **US region** (the privacy notice states the United States).
2. Let the app run its migrations on first start — Flyway is built in. Run it once with a role that can alter
   schema, then switch to the restricted role below.
3. Create two roles:
   - **`seekfolio_api`** — the only credential the server holds. `SELECT` on the job and board tables;
     `SELECT/INSERT/UPDATE/DELETE` on the account, session, token, saved-search, alert and crawl-request
     tables. A leaked server credential then cannot rewrite job data.
   - **`seekfolio_crawl`** — writes job and board tables. **Used from the laptop only. Never put it on Render.**
4. Load the fictional postings once:
   `psql "<neon-url>" -f seekfolio-api/src/main/resources/db/demo/demo-jobs.sql`
   It is safe to re-run; it inserts nothing the second time.

## 6. Cloudflare Pages

Deploy the contents of `seekfolio-site/` — direct upload with `wrangler` is fine and needs no Git remote.
`seekfolio-site/_headers` is already in Cloudflare's format and carries the Content Security Policy; do not
edit it. Add `seekfolio.org` as a custom domain and point Porkbun's DNS at Pages.

Before the first deploy, run `node tools/build-legal.mjs` so the generated legal pages match their sources, and
`node tools/build-legal.mjs --publish-check`, which must print "legal pages are publishable".

**Delete the four prototype pages from the copy you upload.** They are throwaway design experiments that
no shipped page links to, but Pages would serve each one at its own URL, and `robots.txt` allows
everything, so a search engine that finds one would index it. On a site whose whole purpose is to be read
by interviewers, a half-finished prototype is worse than a missing page. From the uploaded copy only —
leave them in the repository:

```
rm bubbles-lab.html bubbles-lab.css bubbles-lab.js
rm hero-prototype.html hero-prototype.js
rm portal-lab.html portal-lab.css portal-lab.js portal-sim.js
rm walk-lab.html walk-lab.css walk-lab.js walk-narrative.js
```

**Keep everything else, and `bubbles-physics.js` in particular** — its name looks like the lab's, but
`hero-panel.js` imports it for the animated panel on the real login page, so removing it breaks sign-in.
`hero-panel.js`, `hero-narrative.js` and `bubbles.js` are likewise live code. `portal-sim.js` and
`hero-prototype.js` really are prototype-only: `hero-panel.js` names both in comments but imports neither.

After deleting, confirm nothing is missing: `grep -rho 'from "\./[^"]*"' *.js | sort -u` must name only
files that still exist.

## 7. Mail and DNS at Porkbun

1. Add SPF, DKIM and DMARC records for the chosen mail provider. **Without these, Gmail junks the sign-in
   links and the whole demo looks broken** — this is the longest-lead item, so start it first.
2. Add an email forward: **`privacy@seekfolio.org` → `jossanritika@gmail.com`**. That address is published on
   five legal pages and in the site footer, and it bounces until the forward exists.

## 8. Check it works, in this order

1. Render's log shows the app started and Flyway applied migrations through V13.
2. `https://seekfolio.org/` serves the site; `https://seekfolio.org/api/jobs` answers (401 when signed out is
   correct — the jobs API requires sign-in).
3. Request a sign-in link, confirm it **arrives in an inbox and is not in spam**, and that it signs you in.
4. The Jobs tab shows about 20 postings, and the country, state and city filters offer options.
5. Settings: download your data, then delete the account, both succeed.
6. Confirm the API cannot be reached without the secret in a way that changes your rate-limit key: send a
   request with a forged `X-Seekfolio-Client-Address` and no secret, and confirm it is ignored.
7. `curl -sI https://seekfolio.org/ | grep -iE 'content-security-policy|strict-transport|x-frame'` returns all
   three. `_headers` is only a request to Cloudflare: a typo in it fails silently, leaving the site with no CSP.
8. `curl -so /dev/null -w '%{http_code}\n' https://seekfolio.org/portal-lab.html` returns 404, confirming the
   prototype pages of section 6 were left out of the upload.
9. The consent banner appears on first visit, and declining it stops any request to `clarity.ms`. Creating the
   two analytics accounts and checking them is its own page: **`analytics-setup.md`**.

## 9. Decisions the owner must make before this can finish

Nothing below can be decided by the person doing the infra work. Collect these first; items 1 to 3 are
blocking.

| # | Decision | Why it blocks | Notes |
| --- | --- | --- | --- |
| 1 | **Which mail provider** | Sign-in is the only way into the app, and sign-in is an email. Without a provider there are no `SEEKFOLIO_MAIL_*` values and nobody can sign in | **Brevo** free tier is 300/day (~9,000/month); **Resend** free is 3,000/month. At ~100 users a day the volume plausibly reaches 2,000–5,000 messages a month, so Resend is marginal and Brevo is the safer fit. **This is the critical path** — DNS records have to propagate and the provider has to verify the domain, which takes hours to a day |
| 2 | **Public or private GitHub repository** | Render's free tier builds from a connected repo (or a registry image); this repo has no remote | A public repo is a real portfolio asset — a reviewer can read the code. **Before any public push, scan the whole git history for secrets.** The pre-commit hook blocks newly staged secrets, which says nothing about commits already made. `.env` and `seekfolio-api/.mvn/truststore.jks` are git-ignored, but that must be verified against history, not assumed |
| 3 | **The `privacy@seekfolio.org` email forward** at Porkbun, to the owner's personal address | That address is published on five legal pages and in the footer of every page. Until the forward exists, mail to it bounces | Porkbun includes email forwarding at no cost |
| 4 | *Optional:* a **Google OAuth client** | Not blocking — email sign-in works alone, and Google's endpoints simply answer 404 when the two variables are unset | Redirect URL to register: `https://seekfolio.org/api/auth/google/callback` |
| 5 | *Optional:* an **`NVD_API_KEY`** | Not blocking; `make audit` (the dependency vulnerability scan) has never completed without one — the NVD download stalls | Free from the NVD. Nothing deploys differently either way |

## 10. Do not

- Run any crawl, probe or import command, or set `LIVE_CRAWL`. Nothing in production may contact a job board.
- Create a Render Postgres (it expires and is deleted).
- Put any secret in `wrangler.toml` `[vars]`, in the repo, or in a client-side file.
- Enable the Hunter contact lookup.
- Push anything to a public repository without the owner's explicit say-so.
