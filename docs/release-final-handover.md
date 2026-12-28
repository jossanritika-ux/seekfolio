# Release `release/final` — handover

**Branch:** `release/final`. Base: `dd45835 fix: make browsers check for newer scripts and styles on
every visit`, the commit now live on `main`. 14 commits, 105 files.

**The `_headers` caching fix is kept exactly as deployed.** `/*.html`, `/*.js` and `/*.css` still say
`Cache-Control: public, max-age=0, must-revalidate`. This release only *adds* a block to that file (a
path-specific policy for the sign-in confirm page, below); it changes none of the caching rules.

**Nothing here was deployed, uploaded or migrated.** No live database was touched, no dashboard was
opened, no crawl was started. Everything below was built, run and tested on one laptop.

---

## 1. What is in it

The database schema is **unchanged** (`V1`–`V16`, byte-for-byte identical to `main`), so **there is no
migration to apply**.

| Commit | What it does |
| --- | --- |
| `a06eada` | Privacy Notice: says that your fit rules are sent with each job search, and what happens to them |
| `977a6ee` | The resume preview and the downloads are laid out like a resume; line breaks in resumes stored earlier are repaired once; the fit card's footer no longer covers the rules on a short window |
| `1ef257d` | Applications live on the account with the real date they were marked, not only in the browser with a hard-coded "Dec 4"; signing in merges the browser's list without making duplicates |
| `93c55a0`, `6434f46` | Posting keywords are real skills and tools, not sentence fragments (733-term vocabulary); `.NET` keeps its dot, and a single word is never treated as a phrase |
| `8185f20` | The emergency-crawl check reads nothing when the crawl is off, and no posting text when it is on |
| `6adad58` | Today loads only what it shows, through `POST /api/jobs/today`: about 16 KB a visit instead of about 4.5 MB |
| `1cf01f2` | The desk scene is not shown on a phone, where it stood on top of the sign-in form; the stale share image saying "PORTFOLIO DEMO" is gone |
| `5b86b54` | Privacy Notice: says where your sessions can actually be seen, and which action ends what |
| `7b66ad8` | **Security.** `/api` request bodies capped at 64 KB (`413 too_large`); deleted accounts are now really erased after 7 days — the purge used to run only after a crawl, and nothing crawls on Render; the whole app is masked from Clarity by default instead of only when a resume is stored; the crawl role's `select` narrowed to the 9 tables it reads; a Hunter source link with a `javascript:` scheme is dropped rather than rendered |
| `d48e10c` | "Download my data" lists your signed-in devices (created, last used, expires, browser), so the export now covers every table holding personal data. The session hash is never included |
| `e466038` | A test that pinned an order the JVM randomises, and so failed about half of all `verify` runs, on every branch |
| `e2c2a78` | **The emailed sign-in link no longer signs you in on a GET.** It opens a plain page, with no script, showing the masked address and one button; the button POSTs and that is what spends the token. A mail scanner that prefetches the link no longer burns it, and a cross-site auto-submitted form is refused. The email wording now says so |
| `2e02c49` | The two queries that walk every open posting (keyword frequencies, custom-skill matching) are capped: 2 at a time, 3 s to wait for a turn, 5 s statement timeout. Over that they degrade — no keywords, "not stated" — instead of failing |

**New required environment variable: none.** Two new optional settings, both with working defaults:
`SEEKFOLIO_API_BODY_MAX_SIZE` (`64KB`) and `seekfolio.scans.*` (2 permits, `PT3S`, `PT5S`). Leave both
unset.

---

## 2. Deploy, in order

```sh
git fetch origin
git checkout release/final
git pull --ff-only origin release/final
```

### Step 1 — database: nothing to migrate

Confirm it before going on, as the `seekfolio_api` role:

```sh
psql "$SEEKFOLIO_API_URL" -c "select max(version) from flyway_schema_history"
```

Expect `16`. If it is lower, stop and say so.

### Step 2 — grants: one hand-run revoke (optional, do it any time)

This narrows the crawl role from "every table" to the nine it reads. The release works without it. Run
as the Neon **owner**:

```sql
revoke select on all tables in schema public from seekfolio_crawl;
grant select on
  job, job_raw, board, crawl_status, crawl_board_success, board_probe_miss,
  crawl_request, crawl_request_board, flyway_schema_history
  to seekfolio_crawl;
```

Check it:

```sql
select table_name from information_schema.table_privileges
 where grantee = 'seekfolio_crawl' and privilege_type = 'SELECT' order by table_name;
```

Expect exactly those nine. Known and intended consequence: the alert run that fires on crawl-completed
reads `users` and `saved_searches`; under the crawl role it already could not write `alert_log`, so it
failed anyway — now it fails one step earlier. Alerts in serve mode are unaffected.

**Do not** run `ALTER ROLE seekfolio_api SET statement_timeout`. It is written up in
`seekfolio-api/README.md` as a possibility, deliberately not applied: it would also apply to the crawl's
long upserts. The caps in `2e02c49` are per statement and do not need it.

### Step 3 — environment variables

Nothing to add or change, on Render or on Cloudflare Pages.

### Step 4 — the API on Render

Deploy the `release/final` commit. The image builds on `eclipse-temurin:21` and was built and run from
this exact tree.

### Step 5 — the website

From the **repository root**, so that `functions/` is included:

```sh
sh tools/prepare-pages.sh
npx wrangler pages deploy dist --project-name <name>
```

**Deploy the API and the website together, in that order.** They are not independent this time: the new
sign-in confirm page needs the `form-action 'self'` exception that `_headers` adds, and the new Today
page needs `POST /api/jobs/today`, which only the new API serves.

### Step 6 — cache

Nothing to purge. `_headers` already makes browsers revalidate every script and stylesheet.

---

## 3. Live check, about ten minutes

Signed out to begin with, on seekfolio.org.

| # | Do this | Expect |
| --- | --- | --- |
| 0 | `curl -sI 'https://seekfolio.org/api/auth/email/verify?token=x' \| grep -i content-security` | A policy containing **`form-action 'self'`**, not `form-action 'none'`. **If it says `'none'`, stop and tell me: nobody will be able to sign in.** This is the one thing I could not test locally |
| 1 | Open the home page on a **phone** | The split panel; **no stick figure** anywhere near the sign-in form |
| 2 | Ask for a sign-in link; read the email | It says the link opens a page with a button to finish signing in |
| 3 | Open the link | A plain page naming the masked address with a **"Sign in" button** — you are *not* signed in yet. Press it: now you are |
| 4 | Open the same link again | A neutral "this link no longer works" page, and you stay signed in from step 3 |
| 5 | The notice box appears | Two tick boxes; **Accept** stays grey until both are ticked; the ticks are **white on a dark square**, not black |
| 6 | Walk the onboarding | "Step 1 of 3", and on every step the left panel (a card at the top on a phone) explains the field you are filling |
| 7 | Upload a resume, then open the resume preview | Paragraphs are kept; headings and bullets look like a resume, not one line per visual row |
| 8 | Open **Today** | "Popping up now" has rows; **no "N days ago"** on them; company logos show |
| 9 | Fit rules → **+ Add skill**, type a skill your resume does not have, press Return | It joins the must-have list, and you are offered the chance to add it to your resume for good |
| 10 | **More rules: deal-breakers**, switch each of the three on | Each is ticked and the list only ever shrinks; with nothing left, **Widen filters** appears |
| 11 | Open a job → **Tailor** | Several suggestions, each a real skill or tool from the posting, never a sentence fragment |
| 12 | Mark a job applied, then sign in again in a private window | The application is there, with the real date, and **not duplicated** |
| 13 | Settings → **Download my data** | JSON with `account`, `profile`, `resume`, `fitRules`, `saved`, `applications`, `consents`, `searches`, `alertedJobs` and **`sessions`** — and no field holding a session hash |
| 14 | Settings → **Delete my account** | Signed out at once; that address cannot sign in again |

---

## 4. Rolling back

No database change, so a rollback is only a redeploy — but **roll the API and the website back
together**, website first.

1. **Website:** in Cloudflare Pages, promote the previous deployment. Or, from a clone at `dd45835`:
   `sh tools/prepare-pages.sh && npx wrangler pages deploy dist --project-name <name>`.
2. **API:** in Render, roll back to the previous deploy (the `dd45835` image). No database step.
3. **Grants** (only if step 2 of the deploy was run): as the owner,
   `grant select on all tables in schema public to seekfolio_crawl;`
4. **Environment variables:** nothing to undo.

Why together: roll the website back alone and the sign-in confirm page loses its `form-action` exception,
so nobody can finish signing in. Roll the API back alone and Today loses `POST /api/jobs/today`.

If **only** sign-in is broken and you need it working this minute, rolling both back to `dd45835` is the
quickest fix and costs nothing: no data written by this release is read differently by the old code.

---

## 5. What was tested here, and what was not

Everything below ran on one laptop against a local PostgreSQL 16 and a local copy of the site. See the
release message for the final test counts.

**Done here.**

- `node --test tools/*.test.mjs seekfolio-site/tests/*.test.mjs` — **511 pass, 0 fail**.
- `sh tools/test-hooks.sh` — **18 pass, 0 fail**.
- `cd seekfolio-api && ./mvnw -B verify` — **BUILD SUCCESS: 1818 unit, 373 integration, 0 failures,
  0 errors, 0 skipped.**
- `docker build` on `eclipse-temurin:21` — succeeds; image about 361 MB.
- **Release rehearsal.** The image run in the `prod` profile, every production guard on, against a local
  PostgreSQL 16. Flyway applied all 16 migrations to an empty database; restarted against the
  already-migrated one it reported "Schema is up to date. No migration necessary." and started in 2.5 s.
- `sh tools/prepare-pages.sh` — `dist/ is ready`, 66 files, 4.8 MB. The **`dist/` folder itself** was
  then served locally and the whole journey below was run against it, not only against the source folder.
- The confirm page was fetched from the running container: `200`, `no-store`, `no-referrer`,
  `X-Frame-Options: DENY`, `form-action 'self'`, **zero `<script>` tags**, and a bogus token gets the
  neutral page.
- **Every page walked in a real browser** (Chromium, Playwright) at 1440×900 and at 390×844, signed out
  and signed in: home, sign-in, the five legal pages, the sample company page, the not-found page, and
  every route of the app. No console error, no page error, no 4xx or 5xx from our own origin, no blank
  page.
- **The four things nobody had checked**, now clicked through at both sizes: the onboarding panel (all
  four steps, teaching panel present at both sizes); adding a custom must-have skill ("Framer" appears
  in the list); and all three deal-breakers — each one ticks and the list only shrinks. On the local
  seed, "Hide on-site-only jobs" removed 4 of 20; the other two removed none, because that seed has no
  agency postings and no posting without pay. Their matching rules are covered by
  `tools/deal-breakers.test.mjs`.
- The phone sign-in page: the desk scene is `display: none`, the form is clear of it, and the bubbles
  are in the page.

**Could not be tested here — please check on the live site.**

- **Anything needing seekfolio.org.** This laptop cannot resolve it, and I did not work around that. So:
  the real Pages Function proxy, the `PROXY_SECRET` pairing, real Brevo delivery, a sign-in link arriving
  in an inbox, Google sign-in (I still do not know whether it is configured on Render), and Clarity
  actually masking a recording.
- **Which `Content-Security-Policy` Cloudflare Pages really sends for `/api/auth/email/verify`.** Both
  the `/*` block and the new path block match it; locally Caddy gives the path block, which is what the
  page needs. That is step 0 of the live check, and the most important line in this note.
- **Whether `Sec-Fetch-Site` really reaches the API through the Pages proxy.** The proxy was changed to
  forward it; the same-origin guard allows a request carrying neither that header nor `Origin`, so if it
  is dropped sign-in still works — the guard just stops helping.
- **The 90-second wake** of Render's sleeping free instance.
- **Neon's real limits.** Nothing here adds a heavier query; `POST /api/jobs/today` reads strictly less
  than the full-list load it replaces, and the two scans that walk every posting are now capped.
- **A real resume.** The repository is public, so only invented text was used.
- **The not-found page.** `dist/404.html` is written and correct, but Cloudflare Pages is what serves it
  for an unknown address; the local Caddy answers an empty 404 instead, so the page itself was read
  rather than seen. Opening any made-up address on the live site is a one-second check.
- **Screen readers.** Checked by markup, not by listening: the tick boxes are `button[role="checkbox"]`
  with `aria-checked`, and the remove buttons carry an `aria-label`.

**One observation, not changed.** On a phone, the analytics banner sits over the bottom of the
onboarding card and can cover the "Choose file" button until it is dismissed. It behaves the same on the
version now live, so it is not a regression; say the word and it is a small fix.
