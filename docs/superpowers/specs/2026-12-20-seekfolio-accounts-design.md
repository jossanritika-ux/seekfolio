# SeekFolio accounts — design

Status: written 2026-12-20, awaiting owner review. Slice after ingestion (see
`2026-12-19-seekfolio-ingestion-design.md`, "Identity and persistence").

## 1. Goal

Turn SeekFolio from an anonymous, read-only job feed into a product with users.
People sign in, and the app keeps their saved state on the server and emails them
alerts about new matching jobs. Visitors who are not signed in see only a
landing and login page.

## 2. Decisions (owner, 2026-12-20)

| Question | Decision |
| --- | --- |
| Scope of v1 | Identity, saved per-user state, and alert emails |
| Sign-in methods | Email link and Google. No Apple, no passwords |
| Alerts | Each user picks: after each crawl, daily or weekly. Default: daily |
| Resumes | Only the extracted profile fields are stored. The uploaded file is never kept |
| Access | **Sign-in is required to see jobs.** `/api/jobs` and `/api/jobs/{id}` answer 401 without a session. (The owner first chose public browsing, then changed to this on the same day; this is the final decision.) |
| Auth approach | Built inside the Java app with Spring Security. Sessions live in our PostgreSQL. No hosted identity service |

Not in v1: billing, Apple sign-in, resume file storage, an admin panel, the paid
contacts feature (still disabled), the demand-driven crawl.

## 3. Architecture

- New module `design.seekfolio.accounts` beside `ingest`, `jobs` and `contacts`. Allowed
  dependencies: `accounts` may read from `jobs` and `shared`. `jobs`, `ingest` and
  `contacts` never depend on `accounts`. ArchUnit (`ModuleBoundaryTest`) enforces it.
- Alerts are triggered by an event. When a crawl finishes, `ingest` publishes a
  `CrawlCompleted` event through an interface in `shared`; `accounts` listens. The
  one-way `ingest -> jobs` dependency is untouched.
- Authentication is a Spring Security filter chain in `accounts`. The read API
  (`jobs`) is protected by that chain's authenticated-request rule, not by importing
  `accounts`.
- The browser and API stay same-origin behind Caddy, so sessions are plain cookies
  and no CORS rule is needed for them.

## 4. Data model (Flyway migrations V6 onward)

- `users`: id, email (unique, lower-case), email_verified_at, created_at, last_seen_at,
  alert_frequency (`AFTER_CRAWL` | `DAILY` | `WEEKLY`, default `DAILY`),
  last_alert_at, deleted_at.
- `user_identities`: user_id, provider (`google` | `email`), provider_subject. Unique
  on (provider, provider_subject).
- `login_tokens`: id, email, token_hash (SHA-256), expires_at (15 minutes), used_at,
  requested_from (address). Single use.
- `sessions`: id_hash (SHA-256 of the cookie value), user_id, created_at, last_used_at,
  expires_at (30 days sliding), user_agent.
- Per-user state: `profiles` (fields extracted from the resume), `saved_jobs`
  (user_id, job_id), `applications` (job, status, timeline), `fit_rules` (versioned
  JSON), `saved_searches` (filters used for alerts).
- `alert_log`: user_id, job_id, sent_at, so a job is never emailed twice to a user.
- Deleting a user cascades to everything above. Saved job ids may refer to jobs the
  retention rule has since deleted; the app shows them as "no longer available".

## 5. Security requirements

- Tokens and session ids: at least 256 bits from `SecureRandom`, stored only as
  hashes, compared in constant time. The session id is regenerated at sign-in.
- Cookie `__Host-session`: `Secure`, `HttpOnly`, `SameSite=Lax`, path `/`, no
  domain. Local development over plain HTTP uses a documented dev setting that is
  rejected in the `prod` profile.
- CSRF: every state-changing request must carry a token in a header that a
  cross-site page cannot set. `GET` never changes state.
- Email-link requests are rate limited per address and per IP. The response is the
  same whether or not the address has an account (no enumeration). Email sends per
  address per hour are capped.
- Google: OpenID Connect authorization-code flow with `state`, `nonce` and PKCE.
  Only an ID token with `email_verified=true` is accepted. Accounts link by verified
  email only.
- Alert emails carry a one-click unsubscribe link and the `List-Unsubscribe` and
  `List-Unsubscribe-Post` headers.
- Logs never contain tokens, session ids, full email addresses, or profile content.
  A canary test covers it, like the existing log-hygiene tests.
- Page security policy: `form-action` changes from `'none'` to `'self'` so the login
  form can submit. Nothing else is loosened. Google sign-in is a top-level redirect,
  so no `connect-src` change.
- Errors use the existing `{"error": ...}` shape. 401 for anonymous, 403 for a failed
  CSRF check, 429 with `Retry-After` for rate limits.
- Privacy: "Delete my account" removes the user and all dependent rows.
  "Download my data" returns them as JSON. Stored personal data is limited to what
  section 4 lists.
- Production profile: the rate-limit, cookie and CORS settings extend
  `application-prod.yml`; a guard refuses to start `prod` with the dev sign-in switch on.

## 6. API (JSON, same-origin)

Anonymous: `POST /api/auth/email`, `GET /api/auth/email/verify`,
`GET /api/auth/google`, `GET /api/auth/google/callback`.

Signed in: `POST /api/auth/logout`, `GET /api/me`, `GET`/`PUT /api/me/state`,
`POST`/`DELETE /api/me/saved/{jobId}`, application endpoints under
`/api/me/applications`, `GET`/`POST`/`DELETE /api/me/searches`,
`PUT /api/me/alerts`, `GET /api/me/export`, `DELETE /api/me`, plus the existing
`GET /api/jobs` and `GET /api/jobs/{id}`.

## 7. Alerts

- A crawl-completed event starts the alert run (inside the crawl lock, after
  retention).
- Matching runs on the server, using the places, job families and fit signals the
  jobs API already computes, against each user's saved searches. New means
  `first_seen_at` later than the user's last alert.
- `AFTER_CRAWL` users get one email per crawl at most. `DAILY` and `WEEKLY` users get
  one batched email at most once per 24 hours or 7 days. One email per user per run,
  capped in size, never repeating a job (`alert_log`).
- A `Mailer` interface has two implementations: one that prints to the console
  (development, tests) and one that calls a real provider (production). Provider
  choice (Amazon SES, Resend or Postmark) is open and needs a short cost comparison
  with current prices before it is made. The sender domain needs SPF, DKIM and
  DMARC records.

## 8. Frontend (new screens need the owner's design approval before building)

- Signed-out landing and login page, starting from the existing non-integrated
  prototype `hero-prototype.html` (Google button, email field, story panel, short
  video). The Apple button is removed. The video must be compressed for the web.
- After sign-in the app looks as it does today. Additions only: an account menu
  (sign out, alert settings, delete account, download my data), a first-time
  "import saved jobs and settings from this browser" prompt that copies existing
  `localStorage` state into the account, and an alert settings panel in the style of
  the fit-rules panel.
- The job pages call the API with the session cookie and the CSRF header. A 401
  returns the user to the login page.

## 9. Testing

Unit tests for tokens, sessions, rate limits and alert matching. Testcontainers
integration tests against real PostgreSQL. Security tests: token reuse and expiry,
enumeration, CSRF, session fixation, cookie flags, cross-user access (user A can never
read or change user B's state). A dev-only sign-in switch for local demos and tests,
refused in `prod`. An ArchUnit rule for the new module boundary. The existing
end-to-end and log-hygiene tests are extended to run signed in.

## 10. Build phases (each becomes plan tasks)

1. `accounts` module, sessions, email links, the dev sign-in switch, protection of the
   jobs API.
2. Google sign-in.
3. Per-user state and the `localStorage` import.
4. Saved searches and alerts, the `Mailer`.
5. Account deletion and export.
6. Login page, account menu and alert settings screens (after design approval).

## 11. Risks and open items

- **Email deliverability.** Sign-in links depend on mail reaching inboxes. Needs a real
  domain and DNS records, so end-to-end testing waits for deployment. Until then the
  console mailer is used.
- **Google OAuth setup.** Needs a Google Cloud project and OAuth client created by the
  owner. Redirect addresses for local, staging and production must be registered.
- **Corporate network.** The local sign-in flow runs through a TLS-intercepting proxy;
  the existing truststore handles Java's outbound calls to Google.
- **Sign-in required means a smaller audience** and no search-engine indexing of jobs.
  This is an owner decision.
- **Open:** the email provider, session lifetime numbers (30 days assumed), the final
  login page design, and which video clip to use.
