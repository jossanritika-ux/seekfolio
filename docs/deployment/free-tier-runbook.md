# Free-tier deployment runbook

> Written 2026-12-25. Owner's constraints: **$0, no credit card anywhere**, about **100 users a day**,
> slow responses acceptable, and **no crawler is hosted** — not the scheduled crawl, not the emergency crawl.
> Vendor limits below were read from the vendors' own pages on 2026-12-25 and change often; re-check before signing up.

## 1. What runs where

```
seekfolio.org  (DNS at Porkbun)
  └── Cloudflare Pages ............ the static site in seekfolio-site/
        └── /api/*  Pages Function . reverse-proxies to the API, so the browser
                                     only ever talks to seekfolio.org
              └── Render free web service ... the Spring Boot API, SEEKFOLIO_MODE=serve
                    └── Neon free Postgres ... the database
```

Nothing else is deployed. No `crawl-worker` process, no `LIVE_CRAWL` on any host, no cron.

**Why a proxy and not a direct call to the API's own hostname.** The session cookie is `__Host-session`
with `SameSite=Lax` (`SessionCookies`). A browser sends that only to the origin that set it, so the API has
to answer on `seekfolio.org` itself. Proxying `/api/*` through Pages keeps one origin and leaves the cookie,
the CSRF header and the CSP untouched.

### Verified free-tier limits

| Service | Free terms (2026-12-25) |
| --- | --- |
| Cloudflare Pages | 500 builds/month, 1 concurrent, 100 custom domains, 20,000 files/site, 25 MiB per asset. Bandwidth not stated on the limits page |
| Render web service | 512 MB RAM, 0.1 CPU, 750 instance-hours per workspace per month. Sleeps after 15 min without traffic, ~1 min to wake. Sleeping consumes no hours. Out of hours = all free services suspended until next month |
| Neon Postgres | No card. Permanent, never paused or deleted for inactivity. 1 GB storage per project, 100 compute-hours per project per month, scales to zero after 5 min idle, wakes in a few hundred ms |

**Do not use Render's free Postgres:** it expires 30 days after creation and is deleted after a 14-day grace
period. Neon holds the data.

**Rejected:** Oracle Always Free (a card, an ARM capacity lottery, and it reclaims instances whose p95 CPU,
network and memory all sit under 20% for 7 days — which this app would, at 100 users a day). Supabase free
pauses after a week idle. Fly.io and Railway no longer have a free tier.

## 2. Code changes this shape requires

Items 1 and 2 are **written** (branch `proxy-fixes`); items 3 and 4 are not. The `prod` profile still defaults
to the VPS shape, and both changes are driven by environment variables that only this deployment sets.

1. **Bind address and port — done.** `application-prod.yml` now reads `server.port: ${PORT:8081}` and
   `server.address: ${SEEKFOLIO_BIND_ADDRESS:127.0.0.1}`. On Render, set **`SEEKFOLIO_BIND_ADDRESS=0.0.0.0`**
   and leave the port alone — Render sets `PORT` itself. Unset anywhere else (the VPS) both keep today's
   values, 8081 on loopback, so only the local Caddy can reach the app.
2. **Client IP through two proxies — done.** `ClientAddress.of` takes the **last** hop of `X-Forwarded-For`,
   which is correct behind exactly one trusted proxy. Here there are two: the Pages Function, then Render's own
   edge, which appends the Function's egress address. Every visitor would therefore look like the same IP, and
   both the sign-in link limits (`seekfolio.accounts.links.per-ip-per-hour`, 5) and the API rate limiter
   (`seekfolio.api.rate-limit`, 20/min in `prod`) would become one budget shared by the whole user base.

   `ClientAddress` now prefers a **secret-guarded header**. Two settings, both empty by default (feature off,
   behaviour exactly as before):

   | Variable | Value on Render |
   | --- | --- |
   | `SEEKFOLIO_API_CLIENT_ADDRESS_HEADER` | `X-Seekfolio-Client-Address` |
   | `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` | 32+ random chars (`openssl rand -base64 48`), the same value the Pages Function holds |

   The **Pages Function must send both headers on every proxied request**:

   - `X-Seekfolio-Client-Address: <the value of CF-Connecting-IP>` — Cloudflare's own view of the client, which
     the Function reads from its incoming request and the client cannot set.
   - `X-Seekfolio-Proxy-Secret: <the shared secret>` — from the Function's secret binding, never from the
     incoming request.

   The Function must **set** both headers, not append them, and should delete any copy it received first: a
   visitor can send either header to Pages, and a repeated header reaches the app as two values of which
   `getHeader` returns the **first**. `headers.set(...)` (or `delete` then `set`) replaces the visitor's value;
   `headers.append(...)` would leave the visitor's value first and hand them their own rate-limit key. Order of
   precedence in the app: the
   guarded header (only when the secret matches, compared in constant time, and the value is an IP literal),
   then the last `X-Forwarded-For` hop while `trust-forwarded` is true, then the connection's address. Config
   alone cannot fix this safely — raising the per-IP limit to compensate removes the abuse protection it exists
   for.

   The secret is the whole protection, so it must reach Render and Pages as a secret binding only. It is never
   logged, never put in an exception message and never returned in a response (`LogHygieneIT`,
   `ErrorResponseHygieneTest`). Rotating it means setting the new value on both sides; while they disagree the
   app falls back to `X-Forwarded-For`, i.e. one shared budget, not an outage.
3. **Quota-exhausted notice** (owner asked for this, wording not yet approved — see section 6).
4. **Heap for 512 MB.** The JVM needs an explicit ceiling or the container is killed. Start at
   `JAVA_TOOL_OPTIONS=-Xmx300m -XX:MaxMetaspaceSize=128m -XX:+UseSerialGC` and confirm against the real heap.

## 3. Settings

`SPRING_PROFILES_ACTIVE=prod` plus `SEEKFOLIO_MODE=serve` (the default).

| Variable | Value | Why |
| --- | --- | --- |
| `SEEKFOLIO_PUBLIC_BASE_URL` | `https://seekfolio.org` | Required; `ProdAccountsGuard` stops start-up without an https URL |
| `SEEKFOLIO_API_CORS_ORIGIN` | `https://seekfolio.org` | Required; `ProdApiGuard` stops start-up without it |
| `SEEKFOLIO_BIND_ADDRESS` | `0.0.0.0` | Required on Render: the default is loopback, which fails the health check (section 2 item 1) |
| `SEEKFOLIO_API_CLIENT_ADDRESS_HEADER` | `X-Seekfolio-Client-Address` | Required here: without it every visitor shares one rate-limit budget (section 2 item 2) |
| `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` | 32+ random chars (`openssl rand -base64 48`) | Required here; the Pages Function holds the same value as a secret binding and sends it in `X-Seekfolio-Proxy-Secret` |
| `SEEKFOLIO_UNSUBSCRIBE_SECRET` | 32+ random chars (`openssl rand -base64 48`) | Required; signs alert unsubscribe links |
| `SEEKFOLIO_MAIL_HOST/_PORT/_USERNAME/_PASSWORD/_FROM` | from the mail provider | Required; `ProdMailGuard` stops start-up without them |
| `SEEKFOLIO_DB_HOST/_PORT/_NAME/_USER/_PASSWORD` | from Neon | Neon requires TLS; append `?sslmode=require` if the driver needs it |
| **`SEEKFOLIO_CRAWL_EMERGENCY_ENABLED`** | **`false`** | No crawler is hosted. Verified: `JdbcCrawlRequests.enqueue` logs "crawl request dropped" and writes no row; `CrawlRequestWorker` takes none. `/api/me/crawl-status` then reports no open request |
| `SEEKFOLIO_GOOGLE_CLIENT_ID/_SECRET` | optional | Google sign-in answers 404 unless both are set. Redirect URL to register: `https://seekfolio.org/api/auth/google/callback` |

`seekfolio.accounts.dev-sign-in-enabled` must stay `false` (the prod guard enforces it).

### Mail

At 100 users a day, sign-in links plus alerts plausibly reach 2,000–5,000 messages a month. Resend's free tier
is 3,000/month, which is marginal; Brevo's free tier is 300/day (~9,000/month). Either needs SPF, DKIM and
DMARC records at Porkbun before mail delivers. See `seekfolio-api/README.md`, "Mail".

## 4. Database roles

Neon's default role owns everything, which the design says it should not. After the first migration run:

- **`seekfolio_api`** — the only credential the hosted app holds. `SELECT` on the job and board tables;
  `SELECT/INSERT/UPDATE/DELETE` on the account, session, token, saved-search, alert and crawl-request tables.
- **`seekfolio_crawl`** — writes job and board tables. **Used only from the laptop**, never set on the server.

A leaked API credential then cannot rewrite job data. Flyway needs a role that can alter schema; run migrations
with the owner role and keep that credential off the server.

## 5. Getting job data in

The crawler stays on the laptop (`make crawl LIVE_CRAWL=yes`, owner-granted each time). Two ways to move what
it finds:

1. **Dump and restore (preferred).** `make db-backup` locally, then restore the job and board tables into Neon
   with the `seekfolio_crawl` role. Jobs are as fresh as the last upload. Nothing listens on the server.
2. **Laptop writes to Neon directly.** Point the laptop's crawl at the Neon host with the `seekfolio_crawl`
   credential. Neon requires TLS, so no tunnel is needed, but the laptop then holds a production write
   credential.

Either way the 60-day retention sweep still prunes closed postings, and a brand-new user whose fit rules match
few stored jobs simply sees few jobs until the next upload — the approved empty states cover that.

### 5a. The hosted demo seeds fictional postings instead

The public demo at seekfolio.org does **not** get either of the above. It is seeded from
`seekfolio-api/src/main/resources/db/demo/demo-jobs.sql`: about twenty invented postings at invented companies,
written for this purpose. No employer's copyrighted posting text and no job board's terms are involved in what
the demo serves.

```
psql "$NEON_URL" -f seekfolio-api/src/main/resources/db/demo/demo-jobs.sql
```

Notes:

- The file is re-runnable. It is one transaction and inserts `ON CONFLICT (source, source_job_id) DO NOTHING`,
  so loading it twice adds and rewrites nothing. To refresh the relative timestamps, delete the seeded rows
  first and load again.
- Timestamps are relative to load time (`now() - interval ...`), so the demo never looks stale. Three postings
  land inside the last 24 hours, which is what the Today page's sliding row wants; the rest spread over ten days.
- It is **data only**. No application code, configuration or migration knows this file exists, and the app
  cannot tell a seeded row from a crawled one: `content_hash` is computed in the SQL by the same recipe as
  `Job.contentHashOf`, so a later real crawl compares hashes sanely instead of churning these rows.
  `DemoJobsSeedIT` proves that against a Testcontainers PostgreSQL with the real migrations.
- Links use the IANA-reserved `.example` TLD, which never resolves, so they are visibly fictional. The UI still
  opens one in a new tab that will not load; set the `url` values to `''` instead if you would rather the app
  say "This posting has no safe link".
- The companies are not in the board configuration, so the API sends no `logoDomain` for them and the frontend
  never requests a favicon. Names already in the frontend's `MARKS` table (Lumen Health, Fernway, Juniper Bank,
  Orbit Labs, Pinewood, Marlow, Northstar Studio, Tidepool Labs, Kestrel Works, Common Ground, Alder Studio,
  Lantern Health, Northwind, Haven) show their drawn marks; the three newer names fall back to initial-letter
  tiles, which is the normal fallback.

The crawler stays on the laptop for development only. The hosted demo is never fed from it.

## 6. When a free quota runs out

Owner's instruction, 2026-12-25: say sign-in is not possible rather than failing silently.

Which quota bites, and what the visitor sees today:

| Quota | Effect | Today |
| --- | --- | --- |
| Neon 100 compute-hours/month | Compute stays suspended until the next month; every query fails. Data is not deleted | API returns 500s; the page shows nothing useful |
| Render 750 instance-hours/month | All free services suspended until the next month | `/api/*` returns the Function's upstream error |
| Cloudflare 500 builds/month | Cannot deploy; the live site keeps serving | No visitor impact |

Because the static site is served by Cloudflare and stays up when the API does not, the notice belongs in the
**frontend**: when `/api/me` fails with a 5xx or does not answer, the login page says so instead of appearing
broken. Wording **approved by the owner 2026-12-25** and now built (`login.js`, `signed-out.js`):

> **Sign-in is unavailable right now.** Please try again later — your saved jobs and applications are safe.

It names no cause on purpose. The frontend sees only a 5xx or no answer, and an exhausted quota, an ordinary
outage and a restart look identical from there, so naming the quota would state something we do not know.

Built as: a 5xx or no answer from `/api/me` shows this in the login page's existing `#auth-status` banner and
turns the Google link and the email submit button off; a later answer brings them back. A 401 is the ordinary
signed-out visitor and is untouched, as is any other 4xx, so no other screen changed.

## 7. Order of work

1. ~~Owner approves the notice wording (section 6).~~ Done 2026-12-25, and built.
2. Code: bind address/port, the client-IP header, the sign-in-unavailable notice, the heap flags (section 2).
3. Create the Neon project, run Flyway with the owner role, create the two roles (section 4).
4. Create the Render service from the local build; set the variables in section 3.
5. Create the Cloudflare Pages project (direct upload with `wrangler`, no git remote) and the `/api/*` Function.
6. Point `seekfolio.org` at Pages from Porkbun; add SPF/DKIM/DMARC for mail.
7. First upload of job data (section 5), then check sign-in end to end.

Still the owner's to decide: mail provider, whether staging exists at all (two free web services plus two Neon
projects fit the quotas on paper, but 750 instance-hours is shared across a workspace), and the legal details
that `docs/legal/` still carries as `[BRACKET]` placeholders.
