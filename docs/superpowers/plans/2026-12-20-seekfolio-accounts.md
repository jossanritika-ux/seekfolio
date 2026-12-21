# SeekFolio Accounts Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Users sign in (email link or Google) to see jobs; the server keeps their saved state; they get alert emails about new matching jobs.

**Architecture:** A new `design.seekfolio.accounts` module in the existing modular monolith. Spring Security protects the API; sessions are random ids stored hashed in PostgreSQL and carried in a `__Host-` cookie; Google uses the OpenID Connect code flow; the crawl publishes a `CrawlCompleted` event that triggers alert emails through a `Mailer` interface (SMTP in production, console in development).

**Tech Stack:** Java 21, Spring Boot 3.5.16, Spring Security, spring-boot-starter-oauth2-client, spring-boot-starter-mail, PostgreSQL + Flyway, JUnit 5, Testcontainers, WireMock, ArchUnit; frontend vanilla JS with jsdom tests.

**Spec:** `docs/superpowers/specs/2026-12-20-seekfolio-accounts-design.md` (owner-approved 2026-12-20; the spec wins over this plan).

## Global Constraints

- Local git only; never push. Commit trailer: `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- No live traffic: never run `make crawl`, `probe-boards` or `record-fixtures` (they need `LIVE_CRAWL=yes`, which only the owner grants). Tests use fixtures, WireMock and Testcontainers only. Google and the mail provider are mocked in tests.
- Never edit an applied Flyway migration; add `V<n>__*.sql`. Next free number is **V6**.
- Every SQL statement is a literal with bound parameters (`SqlConstructionTest` stays green).
- No secret, token, session id, full email address or profile content in any log line or exception message (extend the log-hygiene canary tests).
- Module rules (ArchUnit): `accounts` may depend on `jobs` and `shared`; `jobs`, `ingest`, `contacts` never depend on `accounts`; `ingest` publishes events only through an interface in `shared`.
- Only `Job.of` builds `Job`; no `new ObjectMapper` outside `shared.JacksonConfig`.
- The existing UI does not change except the new screens in Task 10, which wait for owner design approval.
- Per task: `make check` green and `cd tools && npm test` green when frontend files change; one bare `env -i HOME="$HOME" PATH="$PATH" make verify` at the end of each task. No mutation runs or review loops until the owner starts the hardening pass.
- Error bodies keep the existing `{"error": "..."}` shape: 401 `unauthenticated`, 403 `csrf`, 429 with `Retry-After`.

## Review Focus

Failure modes the spec implies that no single task's happy path exercises (each is pinned by a test in the owning task):

1. User A reads or changes user B's saved state or applications (Task 5).
2. A login link used twice, used after 15 minutes, or used from a second request (Task 2).
3. Email enumeration: the response and timing for an unknown versus known address (Task 2).
4. A session or token still working after logout, account deletion, or expiry (Tasks 2, 8).
5. A hostile or oversized JSON body for state, searches or fit rules (Tasks 5, 6).
6. The same job emailed twice, or an alert flood after a long outage (Task 6).
7. Cookie flags or the dev sign-in switch leaking into the `prod` profile (Tasks 1, 2).

---

### Task 1: Foundations: module, schema, security wiring, shared pieces

**Files:**
- Create: `seekfolio-api/src/main/java/design/seekfolio/accounts/package-info.java`, `AccountsProperties.java`
- Create: `seekfolio-api/src/main/java/design/seekfolio/shared/ClientAddress.java`, `shared/RateLimiter.java` (moved from `jobs`, made public), `shared/CrawlCompleted.java`, `shared/CrawlEvents.java`
- Create: `seekfolio-api/src/main/resources/db/migration/V6__accounts.sql`
- Modify: `seekfolio-api/pom.xml` (add `spring-boot-starter-security`; the oauth2-client and mail starters are added in Tasks 4 and 7), `application.yml`, `application-prod.yml`, `jobs/JobApiController.java` (use the shared `ClientAddress` and `RateLimiter`), `ModuleBoundaryTest.java`
- Test: `shared/ClientAddressTest.java`, `shared/RateLimiterTest.java` (moved), `accounts/AccountsPropertiesTest.java`, `ModuleBoundaryTest.java`, `accounts/AccountsSchemaIT.java`

**Interfaces:**
- Produces:
  - `shared.ClientAddress.of(HttpServletRequest, boolean trustForwarded): String` (last `X-Forwarded-For` hop only when trusted; same behavior as today's private method in `JobApiController`)
  - `shared.RateLimiter` with `RateLimiter(RateLimit settings, Clock)` and `long tryAcquire(String key)` (0 = allowed, else wait milliseconds)
  - `shared.CrawlCompleted(Instant finishedAt, boolean succeeded)` and `shared.CrawlEvents` with `void publish(CrawlCompleted)` and `void onCompleted(Consumer<CrawlCompleted>)`
  - `accounts.AccountsProperties(String publicBaseUrl, Session session, LoginLinks links, boolean devSignInEnabled, Alerts alerts)`; nested `Session(Duration lifetime, boolean secureCookie)`, `LoginLinks(Duration lifetime, int perAddressPerHour, int perIpPerHour)`, `Alerts(int maxJobsPerEmail)`; prefix `seekfolio.accounts`
  - Tables from the spec section 4 that this task owns: `users`, `user_identities`, `login_tokens`, `sessions`

- [ ] **Step 1:** Write `ClientAddressTest` (no forwarded header returns the remote address; with `trustForwarded=false` the header is ignored; with `true` only the **last** hop is used; garbage or blank hops fall back to the remote address) and move `RateLimiterTest` to `shared`.
- [ ] **Step 2:** Write `ModuleBoundaryTest` rules: `accounts..` may depend only on `jobs..`, `shared..` and the JDK/Spring; `jobs..`, `ingest..`, `contacts..` must not depend on `accounts..`; `ingest..` may use `shared.CrawlEvents` only. Run to see them fail or be vacuous, then implement.
- [ ] **Step 3:** `V6__accounts.sql`. `users(id uuid pk, email text unique not null, email_verified_at timestamptz, created_at, last_seen_at, alert_frequency text not null default 'DAILY' check in (AFTER_CRAWL, DAILY, WEEKLY), last_alert_at, deleted_at)`; `user_identities(user_id fk cascade, provider text, provider_subject text, unique(provider, provider_subject))`; `login_tokens(id uuid pk, email text, token_hash bytea unique, expires_at, used_at, requested_from text)`; `sessions(id_hash bytea pk, user_id fk cascade, created_at, last_used_at, expires_at, user_agent text)`. `AccountsSchemaIT` (Testcontainers) proves the constraints (duplicate email rejected, invalid frequency rejected, deleting a user cascades).
- [ ] **Step 4:** Move the limiter and address logic out of `JobApiController`; behavior and existing contract tests unchanged.
- [ ] **Step 5:** `AccountsProperties` with defaults in `application.yml` (`session.lifetime: P30D`, `links.lifetime: PT15M`, `perAddressPerHour: 5`, `perIpPerHour: 20`, `devSignInEnabled: false`, `secureCookie: false` for development) and `application-prod.yml` (`secureCookie: true`, `publicBaseUrl: ${SEEKFOLIO_PUBLIC_BASE_URL}` required https). Extend `ProdApiGuard` (or a sibling guard in `accounts`) to refuse startup in `prod` when `devSignInEnabled` is true, `secureCookie` is false, or the base URL is not https. Test each refusal.
- [ ] **Step 6:** Run `make check`; one bare `make verify`; commit.

### Task 2: Email-link sign-in, sessions and the authentication filter

**Files:**
- Create under `accounts/`: `TokenHasher.java`, `LoginTokenService.java`, `SessionService.java`, `Mailer.java`, `ConsoleMailer.java`, `AuthController.java`, `MeController.java`, `SessionAuthenticationFilter.java`, `SecurityConfiguration.java`, `CsrfHeaderFilter.java`, `JdbcUserRepository.java`, `UserRepository.java`, `AccountException.java`
- Test: `TokenHasherTest`, `LoginTokenServiceTest`, `SessionServiceTest`, `AuthFlowIT`, `AuthSecurityIT`, `AccountsLogHygieneIT`

**Interfaces:**
- Consumes: Task 1 tables, `AccountsProperties`, `shared.ClientAddress`, `shared.RateLimiter`.
- Produces:
  - `TokenHasher.newToken(): String` (32 bytes from `SecureRandom`, URL-safe base64) and `TokenHasher.hash(String): byte[]` (SHA-256); `constantTimeEquals` for byte arrays.
  - `LoginTokenService.request(String email, String requestedFrom): void` (always returns normally; sends mail only if rate limits allow; same observable result for unknown and known addresses) and `Optional<UserId> consume(String token): Optional<UserId>` (single use; expiry enforced; creates the user on first use and sets `email_verified_at`).
  - `SessionService.create(UserId, String userAgent): SessionCookie(String value, Instant expiresAt)`, `Optional<AuthenticatedUser> resolve(String cookieValue)` (slides `last_used_at`, honors `expires_at`, rejects deleted users), `revoke(String cookieValue)`, `revokeAll(UserId)`.
  - `Mailer.send(MailMessage)` where `MailMessage(String to, String subject, String textBody, Map<String,String> headers)`; `ConsoleMailer` logs only that a message was "sent" plus the link in development profile and never in prod.
  - HTTP: `POST /api/auth/email {"email": "..."}` → always `202 {"status":"sent"}` for a syntactically valid email (400 `bad_email` otherwise; 429 with `Retry-After` on limits); `GET /api/auth/email/verify?token=...` → 302 to `/` plus the `__Host-session` cookie on success, 302 to `/?login=expired` on failure; `POST /api/auth/logout` → 204 and clears the cookie; `GET /api/me` → `{ "id", "email", "alertFrequency" }`.
  - `SecurityConfiguration`: stateless filter chain; permits static files and `/api/auth/**`; requires an authenticated session for everything else under `/api/**` (Task 3 applies it to the jobs API); CSRF rule: every `POST`/`PUT`/`DELETE` needs header `X-SeekFolio-CSRF` equal to a value derived from the session (`GET /api/me` returns it as `csrf`).

- [ ] **Step 1:** Unit tests: hashes differ for different tokens; `constantTimeEquals`; a token expires after the configured lifetime (inject a `Clock`); a second `consume` returns empty; the 6th request per address in an hour sends no mail but returns the same `202`.
- [ ] **Step 2:** `AuthFlowIT` (Testcontainers + MockMvc/TestRestTemplate with a capturing fake `Mailer`): request link, extract the token from the captured mail, verify, cookie set with `Secure` only when configured, `HttpOnly`, `SameSite=Lax`, `Path=/`, no `Domain`; `/api/me` works with the cookie; logout invalidates it; the session id in the cookie differs from any earlier anonymous value (fixation).
- [ ] **Step 3:** `AuthSecurityIT`: unknown versus known address give identical status, body and (within a loose bound) latency; a used token fails; an expired token fails; a request with no CSRF header on `POST /api/auth/logout` is `403 csrf`; a cookie forged by changing one character is `401`; `revokeAll` ends every session of the user.
- [ ] **Step 4:** Implement the classes above. Only the **hash** of tokens and session ids is stored. `AccountException` messages carry no email or token.
- [ ] **Step 5:** A dev sign-in endpoint `POST /api/auth/dev {"email": "..."}` exists only when `devSignInEnabled` is true (property-conditional bean, absent otherwise: a test proves a `404` when off). It creates a session without mail for local demos and tests.
- [ ] **Step 6:** `AccountsLogHygieneIT`: with logging at DEBUG, canary email, token, cookie and session values never appear in the captured logs.
- [ ] **Step 7:** `make check`, bare `make verify`, commit.

### Task 3: Protect the jobs API and adapt the existing tests

**Files:**
- Modify: `SecurityConfiguration.java` (rule for `/api/jobs/**`), `application.yml` (nothing new), existing tests that call the jobs API: `jobs/JobApiContractTest`, `CrawlToApiIT`, `security/LogHygieneIT`, `security/ErrorResponseHygieneTest`, `security/SqlInjectionIT`, and any test that issues `GET /api/jobs`
- Create: `accounts/JobsApiProtectionIT.java`
- Modify: `README.md`, `seekfolio-api/README.md` (contract: 401 without a session), `Caddyfile` (no change expected; note in docs)

**Interfaces:**
- Consumes: Task 2 `SessionService`, a test helper `TestSessions.signedIn(MockMvc/RestTemplate)` that uses the dev sign-in or `SessionService.create` directly.
- Produces: `GET /api/jobs` and `GET /api/jobs/{id}` answer `401 {"error":"unauthenticated"}` with no session; unchanged behavior with one. Rate limiting applies per user id when signed in (in addition to per address).

- [ ] **Step 1:** `JobsApiProtectionIT`: anonymous `401` for both endpoints (also for a bad id, so ids are not probed); with a session `200`; with an expired session `401`; the CORS preflight behavior is unchanged; `X-Forwarded-For` rules unchanged.
- [ ] **Step 2:** Add the `TestSessions` helper to the shared test sources and make every existing jobs-API test sign in first.
- [ ] **Step 3:** Update the docs. Run `make check` and bare `make verify`; commit.

### Task 4: Google sign-in

**Files:**
- Modify: `pom.xml` (add `spring-boot-starter-oauth2-client`), `application.yml` (client registration reads `SEEKFOLIO_GOOGLE_CLIENT_ID` / `SEEKFOLIO_GOOGLE_CLIENT_SECRET`; feature off when either is empty), `SecurityConfiguration.java`
- Create: `accounts/GoogleSignInHandler.java`, `GoogleSignInProperties.java`
- Test: `GoogleSignInIT` (WireMock stands in for Google: discovery document, token endpoint, JWKS), `GoogleSignInDisabledTest`

**Interfaces:**
- Consumes: Task 2 `SessionService`, `UserRepository`.
- Produces: `GET /api/auth/google` (redirect to Google with `state`, `nonce` and PKCE `code_challenge`), `GET /api/auth/google/callback`; `UserRepository.linkOrCreate(String provider, String subject, String verifiedEmail): UserId` (links by verified email, never by name).

- [ ] **Step 1:** `GoogleSignInIT` cases: happy path creates the user and a session cookie; the same Google subject signs in to the same user; an email already registered through an email link is linked to the same user; `email_verified=false` is rejected; a wrong `state`, a wrong `nonce`, a bad token signature, an expired ID token and a wrong audience are each rejected with a redirect to `/?login=failed` and no session.
- [ ] **Step 2:** Implement with the standard OIDC authorization-code flow and PKCE; success handler creates our own session and cookie, not an HTTP session.
- [ ] **Step 3:** When the client id or secret is empty, the endpoints answer `404` and nothing starts (test).
- [ ] **Step 4:** Document the owner's setup (Cloud Console OAuth client, authorized redirect URIs for local, staging and production) in `seekfolio-api/README.md`; note the existing truststore covers outbound calls to Google. Run checks; commit.

### Task 5: Per-user saved state

**Files:**
- Create: `V7__user_state.sql`; `accounts/StateController.java`, `StateService.java`, `JdbcStateRepository.java`, `StateRepository.java`, `StateValidator.java`
- Test: `StateValidatorTest`, `StateApiIT`, `CrossUserAccessIT`

**Interfaces:**
- Consumes: `AuthenticatedUser` from the filter; the CSRF rule.
- Produces tables `profiles(user_id pk fk cascade, data jsonb, updated_at)`, `fit_rules(user_id pk fk cascade, version int, data jsonb, updated_at)`, `saved_jobs(user_id fk cascade, job_id text, saved_at, pk(user_id, job_id))`, `applications(id uuid pk, user_id fk cascade, job_id text, status text, timeline jsonb, created_at, updated_at)`; HTTP: `GET /api/me/state` → `{ "profile", "fitRules", "saved": [jobId...], "applications": [...] }`; `PUT /api/me/state/profile`, `PUT /api/me/state/fit-rules`; `POST /api/me/saved/{jobId}`, `DELETE /api/me/saved/{jobId}`; `POST /api/me/applications`, `PUT /api/me/applications/{id}`, `DELETE /api/me/applications/{id}`.
- `StateValidator`: rejects bodies over 64 KB, nesting deeper than 8, unknown top-level keys for `profile` (allow-list: name, title, skills, years, email, site, location), strings over 2,000 characters, and more than 500 saved jobs or 500 applications per user.

- [ ] **Step 1:** `CrossUserAccessIT` first: user B cannot read, overwrite or delete user A's profile, saved jobs or applications (always `404`, never `403`, so existence is not revealed); every repository query is scoped by the authenticated user id.
- [ ] **Step 2:** `StateValidatorTest` for each limit above, including a hostile deeply nested body and an oversized body; `StateApiIT` for round-trips and `403 csrf` without the header.
- [ ] **Step 3:** Implement. Extend the SQL scan and `SqlInjectionIT` for the new repository. Commit after `make check` and bare `make verify`.

### Task 6: Saved searches, alerts and the crawl-completed event

**Files:**
- Create: `V8__alerts.sql`; `accounts/SearchController.java`, `AlertSettingsController.java`, `SavedSearch.java`, `JdbcSearchRepository.java`, `AlertService.java`, `AlertMatcher.java`, `AlertComposer.java`, `UnsubscribeController.java`, `AlertListener.java`
- Modify: `ingest/LockedCrawl.java` (publish `CrawlCompleted` after retention), `jobs/JobRepository.java` plus its JDBC class (`List<Job> openJobsFirstSeenAfter(Instant)`)
- Test: `AlertMatcherTest`, `AlertServiceIT`, `UnsubscribeIT`, `LockedCrawlEventTest`

**Interfaces:**
- Produces: tables `saved_searches(id uuid pk, user_id fk cascade, name text, filters jsonb, created_at)` and `alert_log(user_id fk cascade, job_id text, sent_at, pk(user_id, job_id))`; `SavedSearch.filters` allow-list `{titles[], families[], countries[], regions[], cities[], workMode, minPay}` validated like Task 5 (max 20 searches per user); HTTP: `GET/POST/DELETE /api/me/searches`, `PUT /api/me/alerts {"frequency": "AFTER_CRAWL|DAILY|WEEKLY"}`, `GET /api/alerts/unsubscribe?token=...` (stateless signed token, no login needed, sets frequency to off via a new `alert_frequency` value `OFF`: migration V8 widens the check constraint).
- `AlertMatcher.matches(SavedSearch, Job): boolean` uses the job's places, countries, family title rule and signals exactly as the web filters do.
- `AlertService.runAfterCrawl(Instant finishedAt)`: for each non-deleted user with an alert frequency other than `OFF` whose due time has come (`AFTER_CRAWL`: always; `DAILY`: 24 hours since `last_alert_at`; `WEEKLY`: 7 days), collect open jobs first seen since the user's `last_alert_at` (or the last 24 hours for a new user) that match any saved search and are not in `alert_log`, cap at `maxJobsPerEmail` (default 25), send **one** mail, record the jobs, update `last_alert_at`.

- [ ] **Step 1:** `AlertMatcherTest` table covering each filter field and combinations, with hostile filter values.
- [ ] **Step 2:** `AlertServiceIT` with a capturing `Mailer`: a matching job is mailed once and never again; a second run mails nothing; DAILY users are skipped inside 24 hours; a user with no searches gets nothing; a crawl outage followed by a big batch is capped at 25 jobs with "and N more"; a deleted user gets nothing; one failing send does not stop other users and is logged by exception class only.
- [ ] **Step 3:** `UnsubscribeIT`: the signed link sets the frequency to `OFF` without a session; a tampered or expired token changes nothing; the mail carries `List-Unsubscribe` and `List-Unsubscribe-Post: List-Unsubscribe=One-Click`.
- [ ] **Step 4:** `LockedCrawlEventTest`: `CrawlCompleted` is published once per crawl run, after retention, never in serve mode; a listener failure does not fail the crawl.
- [ ] **Step 5:** Implement; commit after checks.

### Task 7: SMTP mailer and production mail configuration

**Files:**
- Modify: `pom.xml` (add `spring-boot-starter-mail`), `application.yml`, `application-prod.yml`
- Create: `accounts/SmtpMailer.java`, `MailProperties.java`
- Test: `SmtpMailerTest` (an in-process SMTP test server library is not added; use a plain `ServerSocket` fake or mock `JavaMailSender`), `ProdMailGuardTest`

**Interfaces:**
- Produces: `SmtpMailer implements Mailer` using `JavaMailSender`; settings `seekfolio.accounts.mail.{from, host, port, username, password, startTls}` from env `SEEKFOLIO_MAIL_*`; any SMTP provider (Amazon SES, Resend, Postmark) works with configuration only. Production profile requires them (guard) and uses `SmtpMailer`; development uses `ConsoleMailer`.

- [ ] **Step 1:** Tests: headers (`List-Unsubscribe`) pass through; plain-text body only; subject and address header injection attempts (CR/LF) are rejected; a send failure raises `MailFailedException` with no address or body in the message; `prod` refuses to start without host, from-address and credentials.
- [ ] **Step 2:** Implement and document the DNS records (SPF, DKIM, DMARC) the owner must create at Porkbun. Commit after checks.

### Task 8: Account deletion and data export

**Files:**
- Create: `accounts/AccountLifecycleController.java`, `AccountPurgeService.java`
- Modify: `shared/CrawlEvents` listener registration so the purge runs after a crawl (and is also callable on its own), `application.yml` (`seekfolio.accounts.purge-after: P7D`)
- Test: `AccountLifecycleIT`

**Interfaces:**
- Produces: `DELETE /api/me` (CSRF required): sets `deleted_at`, revokes all sessions, returns 204; the session stops working at once and a login link for that address creates a **new** empty account only after purge. `GET /api/me/export` → JSON of the user's row (without hashes), profile, fit rules, saved jobs, applications, searches, alert settings. `AccountPurgeService.purgeDueBefore(Instant): int` hard-deletes users deleted longer than `purge-after` (cascades).

- [ ] **Step 1:** `AccountLifecycleIT`: delete ends the session immediately; the export contains exactly the user's own data and nothing of another user; export of a deleted user is `401`; the purge removes every dependent row (assert counts in each table); sign-in with a deleted-and-not-yet-purged address is refused with the same response as any other.
- [ ] **Step 2:** Implement; commit after checks.

### Task 9: Frontend plumbing (no visual change)

**Files:**
- Create: `seekfolio-site/api.js` (fetch wrapper), `seekfolio-site/session.js`, `tools/api-client.test.mjs`
- Modify: `live.js` (jobs and per-job text calls go through the wrapper), `app.js` only where state is read or written

**Interfaces:**
- Produces: `api.get(path)`, `api.send(method, path, body)` (adds the `X-SeekFolio-CSRF` header from `GET /api/me`, includes the session cookie, returns parsed JSON); a `401` calls `session.onSignedOut()` which navigates to the login route; `session.load(): Promise<Me|null>`; `session.importLocalState()` copies existing `localStorage` keys (`S.liveSaved`, `S.jobState`, `S.opened`, fit rules, profile) to the server once, after an explicit user action, and records that it has run.

- [ ] **Step 1:** Tests in jsdom: CSRF header attached to writes and not to reads; `401` triggers sign-out handling once; import maps every legacy key and sends nothing if the user declines; import is idempotent.
- [ ] **Step 2:** Implement without changing any markup or style. Behavior with the dev sign-in switch on is the same as today for a signed-in user. `npm test` and `make check` green; commit.

### Task 10: Login page, account menu, alert settings (GATED on owner design approval)

**Not dispatched until the owner approves the design.** Inputs when the gate opens: the prototype `seekfolio-site/hero-prototype.html` and `hero-*.js` from the other session, the video decision (which clip, compressed for the web), the exact layout of the account menu and the alert settings panel. The brief for this task will be written then, with the approved mockups, and will cover: the signed-out landing and login page (Google button, email field, no Apple), the account menu (sign out, alert settings, delete account, download my data), the first-time import prompt, the alert settings panel in the style of the fit-rules panel, the CSP `form-action` change from `'none'` to `'self'` in `Caddyfile`, `_headers` and both `<meta>` tags together, and jsdom tests for each flow.

### Task 11: Deployment hooks and docs

**Files:**
- Modify: `README.md`, `seekfolio-api/README.md`, `application-prod.yml` comments, `Caddyfile` notes

- [ ] **Step 1:** Document every new environment variable in one table (`SEEKFOLIO_PUBLIC_BASE_URL`, `SEEKFOLIO_GOOGLE_CLIENT_ID`, `SEEKFOLIO_GOOGLE_CLIENT_SECRET`, `SEEKFOLIO_MAIL_*`), the dev sign-in switch, the cookie rules, the session and token lifetimes, the privacy behavior, and the system-design diagram with the new module and the event. Add the accounts module to the README module tree.
- [ ] **Step 2:** `make check`; commit.

---

## Self-review

- **Spec coverage:** sections 2 and 3 → Tasks 1 and 3; section 4 → Tasks 1, 5, 6; section 5 → Tasks 2, 4, 5, 6, 7; section 6 → Tasks 2, 5, 6, 8; section 7 → Tasks 6, 7; section 8 → Tasks 9 and 10; section 9 → every task plus Task 3's adaptation of existing tests; section 11 open items → Task 4 (Google setup), Task 7 (provider by SMTP configuration), Task 10 (design gate).
- **Consistency:** `X-SeekFolio-CSRF` is defined in Task 2 and used in Tasks 5, 6, 8 and 9. `AuthenticatedUser` and `UserId` come from Task 2. `alert_frequency` gains `OFF` in Task 6 and the Task 1 constraint is widened there. Migration numbers: V6 (Task 1), V7 (Task 5), V8 (Task 6).
- **Order:** 1 → 2 → 3 first (nothing else works without them); 4, 5 and 7 can follow in any order (4 and 5 touch different files); 6 needs 5's `AuthenticatedUser` pattern and Task 7's `Mailer` interface exists from Task 2; 8 after 5 and 6; 9 after 3; 10 after the owner's approval.
