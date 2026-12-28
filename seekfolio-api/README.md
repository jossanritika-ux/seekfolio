# seekfolio-api

A Spring Boot 3.5 / Java 21 modular monolith: it crawls public job boards on a
schedule and serves the result as one read-only JSON endpoint,
`GET /api/jobs` (for signed-in users). See the root [`README.md`](../README.md#system-design-as-built)
for the system-wide picture; this document is the service-level view.

## Modules and the boundary between them

```
design.seekfolio
├── ingest     — fetches, normalizes and stores postings; the only module
│                allowed to reach the network
│   └── adapters — one class per source (Greenhouse, Ashby, Lever, Workday)
├── jobs       — the Job aggregate, its persistence, and the read API
├── accounts   — sign-in, sessions, per-user state, saved searches, alerts,
│                account deletion and export; may read `jobs` and `shared`
├── shared     — events and small contracts several modules use (`CrawlEvents`, `TitleFamilies`)
└── contacts   — the Hunter.io proxy (disabled by default)
```

`accounts` is the only module that knows about users; `ingest`, `jobs` and
`contacts` never depend on it (a crawl tells it about itself through
`shared.CrawlEvents`).

`ingest` depends on `jobs` (it writes `Job`s through `JobRepository`); the
reverse is never allowed, and `jobs` may not depend on `contacts` either —
`contacts` is a leaf feature that knows nothing beyond the one ingest
interface it needs. This is enforced, not just documented: `ModuleBoundaryTest`
runs on every build and fails immediately if any class crosses a boundary
the wrong way. `contacts` may depend on exactly `ingest.PoliteHttpClient` and
`ingest.SourceUnavailableException` — the HTTP seam, nothing else in `ingest`.

## Accounts

| Topic | Behavior |
| --- | --- |
| Sign-in | Email link (token valid 15 minutes, single use, stored only as a hash) or Google. No passwords |
| Sign-in confirm step | The emailed link is a plain `https` URL that opens a page, not a credential a `GET` spends. `GET /api/auth/email/verify?token=…` looks the token up read-only and renders a confirm page whose only control is a plain `<form method="post">` — no script at all, so it behaves the same with JavaScript off — and `POST /api/auth/email/verify` is what spends the token and starts the session. That closes login CSRF (a `SameSite=Lax` cookie rides a top-level `GET`, so an attacker's link used to sign a victim into the attacker's account) and stops corporate mail scanners, which follow every link and used to spend the one-time token before the person clicked. A link that no longer works renders one neutral page for every reason, so holding a link reveals nothing. The confirm page names the address masked (`a•••@example.com`), never in full. `CsrfHeaderFilter` cannot guard a plain form post (its header needs script), so that one path is exempt there and guarded by an `Origin` / `Sec-Fetch-Site` same-origin check (`accounts.SameOrigin`) instead, on top of the token's single use and 15-minute life |
| Session | Random id, stored only as a SHA-256 hash; 30 days, sliding. Cookie `__Host-session` (`Secure`, `HttpOnly`, `SameSite=Lax`, path `/`) when `secure-cookie` is true, otherwise `seekfolio_session` for plain-HTTP development (`prod` refuses the second) |
| CSRF | Every state-changing request needs header `X-SeekFolio-CSRF`; its value comes from `GET /api/me` |
| Dev sign-in | `POST /api/auth/dev` exists only when `SEEKFOLIO_ACCOUNTS_DEV_SIGN_IN_ENABLED=true` (local `.env`); `prod` refuses to start with it on |
| Credential cleanup | Sessions past their expiry, and sign-in tokens expired or used more than 7 days ago (`seekfolio.accounts.cleanup.token-grace`, never under one hour), are deleted after each crawl and once a day in serve mode. `seekfolio.accounts.cleanup.enabled=false` turns both off. The log holds only the two counts |
| Alerts | Per user: off until you choose: after each crawl, daily or weekly (choosing one records your consent and its time; new accounts start off and alerts never go to an account with no recorded consent). One email per run at most, up to 25 jobs, each job at most once per user. Every email has a one-click unsubscribe link (`List-Unsubscribe` headers) |
| Privacy | The resume file is never stored; the text lines extracted from it are kept per user (`resumes` table, deleted with `DELETE /api/me/state/resume` or with the account). `DELETE /api/me` ends the session at once and the account is purged after 7 days (`seekfolio.accounts.purge-after`); `GET /api/me/export` returns the user's own data as JSON, without hashes. Logs never hold tokens, session ids, full email addresses or profile content |

Environment variables, in one place (all required in `prod` except the Google pair):

| Variable | Purpose |
| --- | --- |
| `SEEKFOLIO_PUBLIC_BASE_URL` | `https` origin that starts every emailed link and the Google callback |
| `SEEKFOLIO_UNSUBSCRIBE_SECRET` | at least 32 random characters; signs unsubscribe links |
| `SEEKFOLIO_MAIL_HOST`, `_PORT`, `_USERNAME`, `_PASSWORD`, `_FROM`, `_STARTTLS` | the SMTP account (see Mail below) |
| `SEEKFOLIO_GOOGLE_CLIENT_ID`, `SEEKFOLIO_GOOGLE_CLIENT_SECRET` | optional; both set turns Google sign-in on |
| `SEEKFOLIO_ACCOUNTS_DEV_SIGN_IN_ENABLED` | local development only |

## Configuration

Everything below is `seekfolio.*` in `application.yml` unless noted; defaults
shown are what ships. Secrets (`SEEKFOLIO_DB_PASSWORD`, `HUNTER_API_KEY`) are
environment variables, loaded from `.env` by `make run`/`make crawl`/`make verify` only —
see the root README's Secrets section.

| Property | Default | Meaning |
| --- | --- | --- |
| `server.port` | `8081` | the API's own port |
| `seekfolio.api.cors-origin` | `http://localhost:8080` | the one origin allowed to read `/api/jobs` cross-origin, GET only |
| `seekfolio.api.trust-forwarded` | `false` | read the rate-limit client address from `X-Forwarded-For`'s last hop; only safe behind **exactly one** proxy that sets it itself. With two proxies in front of the app the last hop is the inner proxy, not the client, so every visitor would share one rate-limit budget — use the two settings below as well |
| `seekfolio.api.client-address-header` (env `SEEKFOLIO_API_CLIENT_ADDRESS_HEADER`) | *(empty)* | the header the outermost proxy puts the real client address in, believed **only** when the same request carries the secret below in `X-Seekfolio-Proxy-Secret` and the value is an IPv4/IPv6 literal. Empty (the default) switches the whole mechanism off, and the header is then ignored wherever it comes from. The name used by this deployment is `X-Seekfolio-Client-Address` |
| `seekfolio.api.client-address-secret` (env `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET`) | *(empty, from the environment)* | the secret that proxy must send in `X-Seekfolio-Proxy-Secret`, compared in constant time (`MessageDigest.isEqual`). Empty switches the mechanism off. Never logged, never in an exception message, never returned in a response. Use 32+ random characters (`openssl rand -base64 48`); only the app and that one proxy may hold it, because anyone who learns it can choose their own rate-limit key |
| `seekfolio.api.cache-max-age` | `PT1M` | longest the cached response body is served before a rebuild is forced even without a new crawl (so a closure made by `ClosureSweep` outside a crawl still surfaces) |
| `seekfolio.api.rate-limit.burst` / `.requests-per-minute` | `30` / `60` | token bucket on `/api/jobs` and `/api/jobs/{id}`, per client address and, for a signed-in request, also per user id (each its own bucket of this size; a request must have a token in both) |
| `seekfolio.contacts.enabled` | `false` | master switch for the Hunter proxy; while `false` it answers `503 {"error":"no_key"}` and makes no outbound request — no credit is ever spent |
| `seekfolio.contacts.hunter-api-key` | *(empty, from `HUNTER_API_KEY`)* | never logged, never returned |
| `seekfolio.ingest.max-postings-per-board` | `2000` | per-board cap per crawl; the rest are counted as skipped, not fetched |
| `seekfolio.ingest.workday-refresh-days` | `7` | a Workday posting (no change stamp from its source) is re-fetched once its stored raw payload is this old |
| `seekfolio.ingest.http.*` | see `application.yml` | every limit of the polite HTTP client: timeouts, the two response size caps below, requests/second, retries, backoff, circuit breaker, redirect cap, robots.txt TTLs |
| `seekfolio.ingest.http.max-list-response-size` | `32MB` | longest answer to a board's **list** request (Greenhouse/Ashby/Lever GET, Workday list POST). Ashby and Lever lists carry every posting's full text: on 2026-12-20 OpenAI measured 14.9 MB, Airwallex 8.4 MB, Palantir 6.2 MB. The adapter states `ResponseKind.LIST` at the call site |
| `seekfolio.ingest.http.max-detail-response-size` | `2MB` | longest answer to every other request (a posting's detail, robots.txt, Hunter); `ResponseKind.DETAIL`. There is no request without a kind, so no adapter can silently get the big cap |
| `seekfolio.ingest.http.size-warning-ratio` | `0.5` | a board whose list response is larger than this share of the list cap is flagged `nearCap` in its `BoardQuality` and logged once (board, bytes, limit; nothing else), so the cap is raised before the board starts failing |
| `seekfolio.ingest.retention.closed-days` (env `SEEKFOLIO_INGEST_RETENTION_CLOSED_DAYS`) | `60` | a posting closed more than this many days ago is deleted, with its raw payload, at the end of each crawl (inside the crawl lock; never in serve mode); `0` keeps closed postings for ever, a negative number stops the start-up. Open postings are never deleted. Logs only the number deleted |
| `seekfolio.ingest.closure.required-crawls` | `3` | a posting is closed after this many consecutive successful crawls of its board without seeing it |
| `seekfolio.ingest.closure.empty-answer-min-open` | `1` | a board that lists zero postings while at least this many are stored open is treated as a failed read, not a real closure signal |
| `seekfolio.ingest.schedule.enabled` | `false` | master switch for the in-app timer; **off means nothing ever reaches the network**, which is why tests and a fresh `make run` are silent by default. The intended production use is the external scheduler with crawl mode (below), not this timer |
| `seekfolio.ingest.schedule.interval` / `.initial-delay` / `.stagger` | `PT6H` / `PT1M` / `PT2S` | cadence and start delay of the in-app timer (only when `enabled`; it is 6 hours, the same cadence the external scheduler is meant to run crawl mode at) and per-board stagger within one crawl |
| `seekfolio.mode` (env `SEEKFOLIO_MODE`) | `serve` | `serve` is the web API. `crawl` starts no web server and no in-app timer, runs one crawl and exits (`make crawl`); `rederive` starts no web server and no timer, re-reads the stored raw payloads and exits (`make rederive-places`, below); anything else refuses to start |
| `seekfolio.ingest.boards` | 60 entries (22 from `live.js` + 35 more verified live on 2026-12-20 + 3 Workday) | the configured source boards. Every board of `fixtures/boards.json` (generated from `live.js`'s `BOARDS`) must be present with the same provider, token and company, no board may appear twice, and the extras are pinned by name: `BoardConfigurationTest` enforces all three. Each board also names its `logoDomain` (below) |
| `seekfolio.ingest.boards[].logoDomain` | set on every board | the company's website host (e.g. `figma.com`), lower case, no scheme, port or path; anything else stops the start-up. `/api/jobs` sends it as `logoDomain` on each of the board's postings, so the frontend can draw the logo. Optional: a board without one sends `null` |
| `seekfolio.ingest.families.{design,tech,sales,marketing}.enabled` | all `true` | which job families are kept. A posting is kept when its **title** fits any enabled family. Switch one off in a live deploy with the environment, e.g. `SEEKFOLIO_INGEST_FAMILIES_SALES_ENABLED=false`, then restart (or let the next `make crawl` start). Postings of a family switched off stay in the store until their board has been crawled without them for `closure.required-crawls` crawls |
| `seekfolio.ingest.families.<family>.include` / `.exclude` | see `application.yml` | lists of case-insensitive, unanchored Java regular expressions matched against the title: kept when an include matches and no exclude does. Override a whole list from the environment by index, e.g. `SEEKFOLIO_INGEST_FAMILIES_SALES_INCLUDE_0='sales\|account executive'` and `..._INCLUDE_1=...` (an env list replaces the yml list entirely; do not use a comma inside an expression). An invalid expression stops the start-up with the family, list and position, never the text |
| `seekfolio.ingest.legacy-fresh-extras` | `false` | the rule before families existed: also keep any posting under 24 hours old (up to 15 per Greenhouse board). Redundant now that tech, sales and marketing are families, so off; it exists for the parity tests, whose goldens come from `live.js` |

### Production profile

`SPRING_PROFILES_ACTIVE=prod` adds `application-prod.yml` on top of the defaults above. It is for the VPS, where only the local Caddy talks to the app, and it keeps bandwidth small (`/api/jobs` measured 2.2 MB raw / 0.58 MB gzipped for about 295 jobs while every job carried its full text; without the text it is 0.17 MB raw / 0.02 MB gzipped, see below, so the rate limit stays low):

| Property | `prod` value | Why |
| --- | --- | --- |
| `server.port` | `${PORT:8081}` | the usual 8081 on a VPS, which does not set `PORT`; a managed host (Render) names the port in that variable |
| `server.address` | `${SEEKFOLIO_BIND_ADDRESS:127.0.0.1}` | loopback unless the variable is set, so on the VPS only the local Caddy can reach the app. A managed host that health-checks the container from outside needs `SEEKFOLIO_BIND_ADDRESS=0.0.0.0`, and is then itself the only thing that can route to the container |
| `server.forward-headers-strategy` | `none` | `X-Forwarded-For` is read by the controller itself (below), not by Tomcat |
| `seekfolio.api.trust-forwarded` | `true` | the rate-limit key is the **last** `X-Forwarded-For` hop, the one Caddy added; a client-supplied earlier hop is ignored. Correct behind exactly one proxy; behind two, set `client-address-header`/`-secret` too (above) |
| `seekfolio.api.client-address-header` / `.client-address-secret` | *(empty)* | unset on the VPS, where one Caddy makes the last `X-Forwarded-For` hop the real client. Set both when two proxies are in front of the app, or every visitor shares one rate-limit budget |
| `seekfolio.api.rate-limit.burst` / `.requests-per-minute` | `20` / `20` | low on purpose |
| `seekfolio.api.cors-origin` | `${SEEKFOLIO_API_CORS_ORIGIN}` | required, no default: an unset variable, or a value that is not an `https` origin (scheme and host, optional port, no path), stops the start-up with a message naming the variable |
| `seekfolio.accounts.public-base-url` | `${SEEKFOLIO_PUBLIC_BASE_URL}` | required, no default: an unset variable, or a value that is not an `https` origin, stops the start-up (`accounts.ProdAccountsGuard`); it starts every emailed link |
| `seekfolio.accounts.session.secure-cookie` / `.dev-sign-in-enabled` | `true` / `false` | the same guard stops the start-up if either is set the other way in `prod` |
| `seekfolio.accounts.alerts.unsubscribe-secret` | `${SEEKFOLIO_UNSUBSCRIBE_SECRET}` | required, at least 32 random characters, no default: it signs the unsubscribe link in alert emails, so without it anyone could forge a link that switches another user's alerts off (`accounts.ProdAccountsGuard`). Changing it stops links already mailed from working |
| `seekfolio.accounts.mail.host` / `.username` / `.password` / `.from` | `${SEEKFOLIO_MAIL_HOST}` / `${SEEKFOLIO_MAIL_USERNAME}` / `${SEEKFOLIO_MAIL_PASSWORD}` / `${SEEKFOLIO_MAIL_FROM}` | required, no default: any of them empty, or a from-address that is not one bare address, stops the start-up naming the variable and never the value (`accounts.ProdMailGuard`) |
| `seekfolio.accounts.mail.port` / `.start-tls` | `${SEEKFOLIO_MAIL_PORT:587}` / `${SEEKFOLIO_MAIL_STARTTLS:true}` | port 587 requires STARTTLS (the connection is refused rather than sent in the clear); port 465 means TLS from the first byte |

### Mail (`prod` sends, development prints)

In `prod` every email (sign-in links, alerts) goes through `accounts.SmtpMailer`, plain SMTP configured only by the `SEEKFOLIO_MAIL_*` variables above, so Amazon SES, Resend or Postmark all work: use the SMTP host, username and password the provider gives you and a from-address on a domain you have verified with it. Development and tests use `ConsoleMailer` (nothing leaves the computer; the link is printed only with the `dev` profile, never in `prod`). `SmtpMailer` sends plain text only, refuses any address, subject or header with a line break (header injection), and a failed send raises `MailFailedException`, whose message holds no address or body.

**DNS records to create at Porkbun** (DNS tab of `seekfolio.org`, or whichever domain the from-address uses; replace `PROVIDER` values with what the provider's domain-verification page shows, which differs per provider):

| Type | Host | Value | What it does |
| --- | --- | --- | --- |
| `TXT` | `@` (the domain itself) | `v=spf1 include:PROVIDER-SPF-DOMAIN ~all` (SES: `include:amazonses.com`; Postmark: `include:spf.mtasv.net`; Resend: set on its `send.` sub-domain, copy exactly what it shows) | SPF: names the servers allowed to send as the domain. Only one SPF `TXT` per host: merge `include:` entries into the existing record if there is one |
| `CNAME` or `TXT` (2 or 3 records) | `<selector>._domainkey` (exact names from the provider) | the provider's DKIM values | DKIM: the provider signs each message, receivers check the signature against these records. Wait until the provider's page shows the domain as verified before sending |
| `TXT` | `_dmarc` | `v=DMARC1; p=none; rua=mailto:OWNER-ADDRESS; adkim=s; aspf=s` to start | DMARC: what receivers do with mail that fails SPF and DKIM, and where to send the reports. Start at `p=none`, read the reports for a few weeks, then move to `p=quarantine` and later `p=reject` |

Porkbun takes the host as the part before the domain (`_dmarc`, not `_dmarc.seekfolio.org`). Gmail and Yahoo require SPF, DKIM and DMARC for senders, and the one-click unsubscribe header on alert emails (`List-Unsubscribe-Post`) is only honored for authenticated mail, so do all three before the first live send. Check them with the provider's verification page and a test message to a Gmail address (Show original: SPF, DKIM and DMARC should each say PASS).

Do not enable `prod` on a machine where the app is reachable without a proxy that sets `X-Forwarded-For`: a client could then pick its own rate-limit key.

### Google sign-in

Off by default: `GET /api/auth/google` and `/api/auth/google/callback` answer `404` and nothing of the OAuth client starts, unless **both** `SEEKFOLIO_GOOGLE_CLIENT_ID` and `SEEKFOLIO_GOOGLE_CLIENT_SECRET` are set and not blank (`seekfolio.accounts.google.client-id` / `.client-secret`; the secret is never logged). It is the OpenID Connect authorization-code flow with `state`, `nonce` and PKCE (S256), run by Spring Security's `oauth2Login` and ended by `accounts.GoogleSignInHandler`, which starts our own session and cookie (no HTTP session). The ID token's signature (Google's published keys), issuer, audience, expiry and nonce are checked; any failure, a wrong `state`, or an address Google does not vouch for (`email_verified` not true) ends at `/?login=failed` with no session. A Google account is found by its stable `sub`; otherwise it is linked to the user registered under the same **verified email address** (an email-link user is never duplicated), never by name. Google's endpoints are read from its discovery document at the first sign-in, not at start-up. `seekfolio.accounts.google.issuer` (default `https://accounts.google.com`) is only ever changed by the tests, which point it at a WireMock stand-in for Google and never contact the real one.

**The owner's setup** (one time, in the [Google Cloud Console](https://console.cloud.google.com/)):

1. Create or pick a project, then *APIs & Services > OAuth consent screen*: user type External, app name SeekFolio, a support email, and the scopes `openid` and `email` (nothing sensitive, so no Google verification review). Add yourself as a test user while the app is in *Testing*; publish it to *In production* before real users sign in.
2. *APIs & Services > Credentials > Create credentials > OAuth client ID*, application type **Web application**.
3. **Authorized redirect URIs**: the callback is `<public base URL>/api/auth/google/callback`, and it must match `SEEKFOLIO_PUBLIC_BASE_URL` exactly (scheme, host and port). Register one per place the site runs:
   - local: `http://localhost:8080/api/auth/google/callback` (Google accepts plain http for `localhost` only)
   - staging: `https://<the staging host>/api/auth/google/callback`
   - production: `https://seekfolio.org/api/auth/google/callback`
   No Authorized JavaScript origins are needed (the flow is a server-side redirect).
4. Put the client id and secret in the environment of each place (`SEEKFOLIO_GOOGLE_CLIENT_ID`, `SEEKFOLIO_GOOGLE_CLIENT_SECRET`), the secret in the same secret store as the other keys, never in git. Use a separate OAuth client per environment so a leak of one does not reach the others.

The app's outbound calls to Google (the discovery document, the token endpoint, the signing keys) are ordinary HTTPS from the JVM. On a TLS-intercepting network the truststore that `make trust` builds (`.mvn/truststore.jks`, also handed to `spring-boot:run`) covers them like every other outbound call; on the VPS the JDK's own trust anchors do, as Google uses a public CA. Between the redirect to Google and the redirect back, the browser holds a short-lived `seekfolio_google_state` cookie (`__Host-google-state` where cookies are `Secure`), which ties the callback to the browser that started the sign-in; the pending request itself lives in the server's memory for ten minutes, so a restart in that window only makes the person start again.

## The `/api/jobs` contract

```
GET /api/jobs
```

**A signed-in session is required.** `GET /api/jobs`, `GET /api/jobs/{id}` and
`GET /api/hunter` answer `401 {"error":"unauthenticated"}` to a request with no
live session (none sent, forged, expired, ended, or the account deleted). The
check runs before the controller, so the id of `/api/jobs/{id}` is not looked
at for an anonymous caller: a missing, closed, malformed or existing id all
get the same 401. A CORS preflight (`OPTIONS` with `Origin` and
`Access-Control-Request-Method`) needs no session and is answered as before.
For a signed-in request the response is unchanged. Sign-in is described in the
`accounts` module; the session cookie is `__Host-session` (`Secure`), or
`seekfolio_session` when `seekfolio.accounts.session.secure-cookie` is `false`
(plain-http development only, because a browser silently drops a `__Host-`
cookie that lacks `Secure`; `prod` always uses `__Host-session`). Caddy is
unchanged: it forwards the cookie like any other header.

Rate-limited per client address (429 + `Retry-After` over the limit), cached
with a strong ETag (send `If-None-Match` to get a 304 instead of the body),
CORS-restricted to the one configured origin. A field with no value is
`null`, never omitted.

```json
{
  "fetchedAt": "2026-12-20T10:15:00Z",
  "boardCount": 60,
  "failedSources": ["Gitlab"],
  "jobs": [
    {
      "id": "gh-figma-6201114004",
      "company": "Figma",
      "title": "Senior Product Designer",
      "location": "San Francisco, CA",
      "workplace": "hybrid",
      "foreign": false,
      "country": "US",
      "countries": ["US"],
      "places": [{ "country": "US", "region": "California", "city": "San Francisco" }],
      "posted": "2026-12-18T09:00:00.000Z",
      "postedPrecision": "TIMESTAMP",
      "url": "https://job-boards.greenhouse.io/figma/jobs/6201114004",
      "signals": { "yearsRequired": 5, "skills": ["Figma", "Prototyping"], "sponsorship": "no" },
      "salary": { "min": 150000, "max": 180000 },
      "pay": { "min": 150000, "max": 180000, "currency": "USD", "period": "YEAR" },
      "logoDomain": "figma.com"
    }
  ]
}
```

- **No `text` in the list.** The posting's full text is not part of this
  response; `GET /api/jobs/{id}` serves it (below). On the same 295 open
  postings of the local database (average text 6.8 KB, longest 19 KB) the
  response went from 2,130 KB raw / 538 KB gzipped to 168 KB raw / 20 KB
  gzipped (about 92 % and 96 % smaller), and it no longer grows with the
  length of the postings.
- **`signals`** is what the list needs from the text, worked out from the
  stored text each time the response is built (no migration): 
  `yearsRequired` is the first number of "N+ years ... experience|design"
  (`5` for "5+ years", `3` for "3-5 years" or "3 to 5 years"), or `null`;
  `skills` are the names of the skills the text mentions, in a fixed order
  (`Figma`, `Interaction design`, `Prototyping`, `Design systems`,
  `Accessibility (WCAG)`, `Usability testing`, `User research`, `Wireframing`,
  `Visual design`, `Cross-functional collaboration`, `A/B testing`, `SQL`,
  `B2B SaaS`), `[]` when none; `sponsorship` is `"no"` when the text says it
  will not sponsor, else `"yes"` when it offers sponsorship, else `null`. The
  patterns are verbatim ports of the ones `live.js` used to run on the text
  (`JobSignals`); `JobSignalsTest` replays 40 texts whose expected values came
  from the original JavaScript patterns, and `tools/job-text.test.mjs` checks
  the frontend against the same table.
- **`salary`** is the legacy shape the current frontend's `fitFor` matching
  reads; it is filled **only** when `pay.currency` is `USD` and
  `pay.period` is `YEAR`, and is `null` otherwise. Pay is never converted
  between currencies or periods to make this field non-null.
- **`pay`** is additive: whatever currency and period the posting actually
  stated (`HOUR`, `DAY`, `WEEK`, `MONTH`, `YEAR`, or `UNSPECIFIED` when a
  range was found but no period word was), or `null` when no pay could be
  read at all.
- **`country`** is the one country the location names, or `null` when it
  names none or several; it decides what a bare `$` in the pay means.
- **`countries`** is additive: every country the location names (ISO 3166-1
  alpha-2, sorted), so "Chicago; Seattle; Toronto" is `["CA", "US"]`. Never
  `null`; `[]` when the location names none ("Europe", "Remote"). It always
  contains `country` when that is set. The Country filter reads this field.
- **`places`** is additive: the structured places the location names, in the
  order it names them, each `{"country", "region", "city"}`. `country` is ISO
  3166-1 alpha-2; `region` is the full English name of the state, province or
  territory (US states and DC, Canadian provinces and territories only) and
  `city` the city as written, either of them `null` when unknown. "Remote -
  Canada: Select locations" is `[{"country": "CA", "region": null, "city":
  null}]`. Workplace words (Remote, Hybrid, Campus, HQ, Office) never appear in
  a city. The countries of the places are exactly `countries`; never `null`,
  `[]` when the location names no place. The cascading Country, State/region
  and City filters read this field.
- **`boardCount`** is additive and top level: how many boards are configured
  (the size of `seekfolio.ingest.boards`), an integer. It is read from the
  configuration when the response is built.
- **`logoDomain`** is additive: the website host of the posting's company
  (`figma.com`), read from the board's `logoDomain` in `application.yml` when
  the response is built, or `null` when the board names none. It is not stored
  with the job, so a changed value shows on the next rebuilt response.
- **`posted`** is a date-only `YYYY-MM-DD` string when `postedPrecision` is
  `DATE` (the source gave a day with no time — `live.js`'s own `recent()`
  already special-cases that exact format), otherwise a full instant.
- Nothing else is exposed: no raw crawl payloads, no content hash, no
  internal source ids, no `closedAt`.

### `GET /api/jobs/{id}`

```
GET /api/jobs/gh-figma-6201114004
```

```json
{ "id": "gh-figma-6201114004", "text": "We're looking for a Senior Product Designer..." }
```

The full text of one **open** posting, which the job page fetches when it
opens. Same rate limits (the same buckets as the list), same CORS
rule (one origin, GET only), a strong ETag with `If-None-Match` answered by
304, and `Cache-Control: no-cache` like the list. The id must match
`^[A-Za-z0-9_-]{1,100}$`, else `400 {"error":"bad_id"}` (checked before the
store is touched; it is a bound parameter regardless). An unknown id, or one
whose posting has closed, is `404 {"error":"not_found"}`.

An empty database answers `200` with `"jobs": []` and `"fetchedAt": null`
(no crawl has run yet) rather than an error.

## Security posture, in one place

- **SSRF.** Every outbound request — list or detail, for every source —
  goes through `ingest.DefaultPoliteHttpClient`, the only class in this
  codebase permitted to open a socket to a source board (`ModuleBoundaryTest`
  plus an adapter-specific ArchUnit rule hold this). It resolves DNS itself
  and rejects loopback, link-local, private, and CGNAT address ranges before
  connecting; redirects are followed manually, re-checked on every hop, and
  capped. A URL taken from a source's own payload (e.g. Greenhouse's
  `absolute_url`) is only ever **stored**, never fetched — every fetched URL
  is built from configuration plus a validated id.
- **Rate limiting and politeness.** Per-host token-bucket rate limiting,
  exponential backoff with jitter on 429/5xx, a circuit breaker per source,
  and robots.txt honoured per host (cached; an unreachable robots.txt is
  treated as disallow for an hour, not as allow).
- **Sign-in required.** `/api/jobs`, `/api/jobs/{id}` and `/api/hunter` need a
  session (401 `unauthenticated` otherwise, before any id is validated); the
  jobs endpoints are rationed per client address and per user.
- **Database scans are capped.** Two reads walk every open posting: the
  keyword document-frequency scan (`jobs.JdbcPostingKeywordStore`) and the
  per-skill `ILIKE`-plus-regex read (`jobs.JdbcCustomSkillIndex`). Both can be
  set off again and again by signed-in users with input nothing has cached yet,
  which is how Neon's free compute and the connection pool get used up.
  `jobs.ScanLimiter` allows `seekfolio.scans.permits` of them at once **across
  both together** (default 2); a caller that finds none free waits
  `seekfolio.scans.max-wait` (3 s) and then degrades — keywords answer 200 with
  no keywords, which the Tailor page reads as "not available yet" and falls
  back to its skill patterns from, and a custom must-have skill becomes "not
  stated", exactly as a failed lookup has always done. It also sets
  `statement_timeout` (`seekfolio.scans.statement-timeout`, 5 s) on the
  connection for the duration of those two statements and resets it afterwards,
  so PostgreSQL cancels a pathological one itself and every other statement in
  the application keeps whatever default its role has. A rejection or a
  cancellation is never a 500, and the log carries counts and class names only.
  **A per-role default is the owner's call and is deliberately not applied
  here.** If you want one as a backstop for every statement, not just these two,
  run it yourself against the database and restart the application:

  ```sql
  -- Deliberately NOT applied by this repository. It changes every statement the
  -- role runs, including the crawl's long upserts, so check those first: a crawl
  -- batch that takes longer than the ceiling would start failing.
  ALTER ROLE seekfolio_api SET statement_timeout = '15s';
  -- To see what is set now, and to undo it:
  --   SELECT rolname, rolconfig FROM pg_roles WHERE rolname = 'seekfolio_api';
  --   ALTER ROLE seekfolio_api RESET statement_timeout;
  ```

- **CORS.** `/api/jobs` allows exactly one configured origin, GET only.
- **Response size.** `DefaultPoliteHttpClient` holds every response to one of
  two caps, chosen by the caller: `seekfolio.ingest.http.max-list-response-size`
  (32 MB) for a board's list, `max-detail-response-size` (2 MB) for everything
  else. A body over its cap is cut off while it is being read, or refused at
  once when it announces a larger length; an oversized stream is not buffered
  (`PoliteHttpClientTest`, which also reads a 15 MB Ashby list through the real
  adapter and refuses one just over 32 MB). The message names the host only.
- **Untrusted JSON.** Every mapper in the application comes from
  `shared.JacksonConfig`: default typing off and unsafe polymorphic base types
  blocked (a document cannot name a class), unknown properties skipped and never
  bound, and explicit limits on nesting depth (100), string length (5 MB), name
  and number length and document length (40 MB, above the 32 MB list cap so a
  legitimate list is read whole; `JacksonHardeningTest`; an ArchUnit rule
  forbids any other `new ObjectMapper`).
- **Error responses.** `shared.ApiErrorAdvice` answers an unhandled failure with
  `{"error":"internal_error"}` and logs only the exception class: no stack
  trace, SQL, class name or datasource detail, and `server.error.include-*` is
  `never` for failures outside the controllers (`ErrorResponseHygieneTest`,
  `ErrorAdviceWiringTest`).
- **SQL.** Every statement in the `Jdbc*` repositories is a literal or a literal
  constant with bound parameters; `SqlConstructionTest` scans the source for
  anything built by concatenation and `SqlInjectionIT` round-trips hostile text
  through a real PostgreSQL.
- **Log hygiene.** No posting content, no URLs, no query strings and no
  secrets ever appear in a log line or an exception message —
  `SourceUnavailableException` carries only a host and a status. Two Spring Web
  loggers print content at DEBUG (`DispatcherServlet` prints exception
  messages, the body processors print response bodies, which would be contact
  data and posting text); `application.yml` pins them to INFO so that raising a
  log level to chase a problem does not turn that on. `LogHygieneTest`,
  `LogHygieneIT` and `ConfiguredLoggingTest` search the logs at DEBUG for canary
  strings: posting text, the database password, the Hunter key and a contact.
- **Supply chain.** `make audit` (OWASP dependency-check, fails on CVSS 7 or
  higher; a Maven profile, not part of `make verify`, because it needs the NVD
  download) and the pre-commit secret scan (`tools/secret-scan.sh`); see the root
  README sections 3 and "Git hooks".
- **Secrets.** `HUNTER_API_KEY` and `SEEKFOLIO_DB_PASSWORD` are environment
  variables read via Spring property placeholders; they are never logged and
  the Hunter key is never echoed back by the proxy, including in its error
  responses.

## Running and testing

From the repository root (see the root README for Prerequisites and Database
setup):

```bash
make check     # unit tests only, no Docker, no secrets
make verify    # full build: unit + Testcontainers integration tests (needs Docker)
make run       # starts the API on :8081, loading ./.env
```

`seekfolio.ingest.schedule.enabled` is `false` by default, so `make run`
starts a server that answers `/api/jobs` with an empty list until either the
in-app timer is turned on or a crawl is run with `make crawl` — nothing
reaches a real job board by accident.

## Board registry, tiers and the emergency crawl

Boards live in the `board` table (V10), not only in `application.yml`: the YAML list is the **seed**, inserted on
first start and never overriding a row you disabled. Each board has a status (`NEW`, `ACTIVE`, `PAUSED`, `DISABLED`
after 5 failed crawls in a row, `DO_NOT_COLLECT` for an employer takedown), a tier, health counters, and what it
carried last time (open jobs, countries, job families, average list size, which sets its own response cap under the
global 32 MB / 2 MB ceilings).

- **Tiers.** HOT (a user's fit rules wanted it in the last 14 days): due every 6 hours. WARM: every 24 hours. COLD:
  every 7 days. Each normal crawl run takes the boards that are due (`seekfolio.ingest.tiers.*`).
- **Emergency crawl.** When a user saves **confirmed** fit rules and fewer than `seekfolio.crawl.emergency.min-matches`
  (5) open stored jobs match their titles and places, a request is queued (`crawl_request`, V12). One open request per
  user, 3 per user per day, 200 boards per hour overall, the same request repeated within 24 hours is dropped, a changed
  request replaces a queued one. The user keeps seeing stored jobs; the Today bubble row shows boards as they finish
  (`GET /api/me/crawl-status`).
- **Which boards.** Scored by overlap of each board's learned families and countries with the user's titles and
  places, weighted by its open jobs; about 25 boards; newest-checked first; boards crawled in the last hour, locked,
  disabled or taken down are skipped; NEW boards get at most 20 percent of the slots.
- **It is a different process.** The serving API only queues requests and reads status; it never fetches a job board
  (`ServeModeNeverCrawlsIT`). The worker runs only as `SEEKFOLIO_MODE=crawl-worker` (`make crawl-worker LIVE_CRAWL=yes`,
  no web server, stays up). An emergency fetch is upsert and `markSeen` only: no closure sweep, no `crawl_board_success`
  row, nothing written to the registry, and a per-board PostgreSQL lock keeps it off a board a normal crawl is reading.
- **Finding boards.** `make import-boards FILE=...` and `make probe-boards` (both need `LIVE_CRAWL=yes`) add boards as
  `NEW`; a miss is remembered for 30 days (`board_probe_miss`, V13). `make probe-candidates` is the older node tool.
- **Production database roles (deployment step).** Give the API a database user that can read the job tables and write
  only account and queue tables, and the crawler a separate user that writes the job and board tables, so a leaked
  API credential cannot rewrite jobs.

Settings: `seekfolio.crawl.emergency.{enabled,min-matches,max-boards,per-user-per-day,per-hour-boards,poll-interval,stale-after}`,
`seekfolio.ingest.tiers.*`, `seekfolio.accounts.cleanup.request-retention` (30 days).

### Crawl mode and the crawl lock

```bash
make crawl LIVE_CRAWL=yes   # loads ./.env, runs ONE crawl of every board, then exits (refuses without LIVE_CRAWL=yes)
```

`make crawl` is `seekfolio.mode=crawl`: `ingest.CrawlRunner` runs one
`CrawlService.crawlAll()` and the JVM exits. The web server is not started
(the application is created web-free before the context exists) and
`CrawlScheduler` does not exist, even if `schedule.enabled` is `true`. Exit code
`0` means the crawl ran or was skipped as below; boards that failed are
normal and already in `crawl_status`. A non-zero code means the crawl could
not run at all (for example the database is unreachable). In `serve` mode
nothing changes.

Every crawl, from crawl mode or from the in-app `CrawlScheduler`, runs inside
`ingest.LockedCrawl`, which takes a PostgreSQL **session advisory lock**
(`pg_try_advisory_lock`, one fixed key, `jobs.JdbcCrawlLock`) on a connection
held for the whole crawl and releases it in a `finally`. If the lock is not
obtained the crawl is skipped, one line `crawl already running` is logged, and
crawl mode exits `0`. A session lock dies with its connection, so a crash
cannot leave it held. Lock errors follow the `JobPersistenceException`
convention: SQLState only, no cause.

### Re-deriving countries and places offline

```bash
make rederive-places REDERIVE=yes   # loads ./.env, runs once against the configured database, then exits
```

For postings stored before `countries` (V4) and `places` (V5) existed, or after the place resolvers
improve: `seekfolio.mode=rederive` reads each posting's `job_raw` payload, rebuilds the posting with the
same adapter code a crawl uses (`GreenhouseAdapter.reparse` and its siblings, which share their parsing
with `fetch`), runs the `Normalizer`, and writes **only** `countries` and `places`. It makes no request to
any board: the re-deriver (`ingest.PlacesRederiver`) holds no HTTP client and no adapter instance, there is
no web server and no timer, and `RederiveModeIT` fails if the client is ever used. It refuses to run
without `REDERIVE=yes`, because it writes to the configured database; it takes the crawl lock, so it skips
(and says so) while a crawl runs.

The content hash is left as it is, on purpose. The hash covers `countries` and `places`, so the next crawl
of a board computes a different hash from the stored one and rewrites that posting in full from the fresh
read, which is the right outcome and cannot disagree with the crawl; recomputing it here from a stored
payload could only add a way to. Title, text, URLs, status and the first/last-seen and closed dates are never
touched. It is idempotent: a second run reports everything unchanged. The log holds three counts and no
posting text: `updated`, `unchanged`, and `unparsable` (a payload that no longer parses to its own posting;
that job is left exactly as it was).

### Scheduling the crawl

The crawl is meant to be run by an external scheduler every 6 hours, not by an
always-on app. One macOS example, a cron line (nothing here installs it, and
none has been installed on this machine):

```
0 */6 * * * cd /Users/YOU/code/seekfolio && make crawl LIVE_CRAWL=yes >> /tmp/seekfolio-crawl.log 2>&1
```

The root README, section 4, has a launchd version. A hosted deployment would
use that platform's scheduled-job feature (a cron job, a scheduled container
task, a scheduler-triggered function) to run the same command, one crawl in
crawl mode every 6 hours: the application started with `SEEKFOLIO_MODE=crawl`
and the `SEEKFOLIO_DB_*` variables set, a non-zero exit code counting as a
failed run. Overlapping runs are harmless: the advisory lock skips the later
one.

## Backlog / Future

- **Streaming parse.** A list is read whole into memory (the bytes, the text,
  then the JSON tree), which is why the list cap needs headroom in the heap: a
  14.9 MB list is several times that while it is parsed. Parsing the list as a
  stream, one posting at a time, would keep memory flat and make the list cap a
  politeness limit rather than a memory one.
- **Adaptive per-board caps via the future board registry.** Today two global
  caps apply and `nearCap` tells the owner when a board is outgrowing the list
  cap. Once boards live in a registry (not `application.yml`), each board can
  carry its own cap, learned from the sizes `BoardQuality.listBytes` records
  (for example the largest recent size plus headroom), so one huge board no
  longer raises the limit for all of them.
