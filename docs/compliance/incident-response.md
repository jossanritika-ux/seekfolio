# Incident response: personal data exposed

Private operations note for the owner. It is not published on the site. It covers what to do when personal data
held by SeekFolio may have been exposed (a leaked key or password, a database copy, a bug that showed one user
another's data, a provider breach).

**Notification deadlines below are per the guidance the owner supplied; confirm against the official texts
before relying on them.** Nothing here is legal advice.

## What SeekFolio holds

Email addresses, Google identifiers, profile details and resume text (encrypted by the application with
`SEEKFOLIO_DATA_KEY`), fit rules, saved jobs, applications, saved searches, alert settings, consent records, and
sign-in security data (IP addresses and user agents of sign-in requests and sessions). Users are in the United
States, Canada (outside Quebec) and India. The database is on Neon and the application on Render, both in Oregon.
Email goes through Brevo (France).

## 1. Contain (first hour)

1. Write down the time you learned of it, who found it and how. Keep this note; it is the incident record.
2. Stop the exposure: take the leaking route offline, revoke the exposed credential, or suspend the Render service
   (an offline service is better than a leaking one).
3. End every session if there is any chance a session was taken: as the Neon owner run `delete from sessions;`
   Users sign in again with a new link.
4. Do not delete evidence: no clean-up of logs, tables or the repository history until step 3 is done.

## 2. Preserve evidence

- Save the Render service logs and the Cloudflare analytics/log views for the period before and after the event.
  Technical logs are not kept for any set time (the retention is not configured in this repository), so copy them
  out first.
- Note the Neon project's history and branch state before changing anything, and take a dump with `make db-backup`
  on a trusted machine if the database itself is in question.
- Keep the commit hash that was deployed.

## 3. Assess

Decide, and write down, for each of these:

- What data (categories above), how many users, which countries they are in.
- Whether the data was readable. Profile and resume text are ciphertext without `SEEKFOLIO_DATA_KEY`; everything
  else in the database (emails, fit rules, saved jobs, applications, searches, alert settings, consent records,
  session metadata) is not encrypted by the application.
- Whether it was actually accessed, or only exposed.
- Whether it is still happening, and when it started.
- For Canada, whether there is a **real risk of significant harm** (sensitivity of the data, probability of
  misuse).

## 4. Rotate secrets

Rotate whatever could have been seen, not only what is known to be exposed.

| Secret | Where it lives | How |
| --- | --- | --- |
| `SEEKFOLIO_DATA_KEY` | Render environment; copy in the owner's password manager | Generate a new one (`openssl rand -base64 32`), set it as `SEEKFOLIO_DATA_KEY`, move the old one to `SEEKFOLIO_DATA_KEY_PREVIOUS`. Rows are re-encrypted only when next saved, so a copy of the database taken earlier stays readable with the old key; there is no bulk re-encrypt tool in the repository. Never delete the old key while rows still depend on it, or they become unreadable |
| Database role passwords (`seekfolio_api`, `seekfolio_crawl`) | Render (`SPRING_DATASOURCE_PASSWORD`), `.env.neon` | Run `tools/neon-setup.sh` again (it gives both roles new passwords), then update Render and the crawler machine. Also rotate the Neon owner credential in Neon |
| `SEEKFOLIO_UNSUBSCRIBE_SECRET` | Render | New 32+ character value; unsubscribe links already emailed stop working |
| `SEEKFOLIO_API_CLIENT_ADDRESS_SECRET` and Pages `PROXY_SECRET` | Render and Cloudflare Pages | Change both to the same new value |
| `SEEKFOLIO_MAIL_*` (Brevo SMTP login) | Render | New SMTP key in Brevo, then update Render |
| `SEEKFOLIO_GOOGLE_CLIENT_SECRET` | Render | New secret in the Google console |
| Sessions | `sessions` table | `delete from sessions;` as above |

Check that nothing was committed: `git status --porcelain | grep '\.env'` and the history for the exposed value.

## 5. Notify

Work out who must be told, and when, from the users' locations in step 3.

| Who | When | Notes |
| --- | --- | --- |
| Affected users | As soon as you know who they are and what to tell them; do not wait for the investigation to finish | Plain email from `privacy@seekfolio.org` (via Brevo): what happened, what data, what you did, what they should do (for example watch for phishing to their email address), and how to reach you |
| **India: CERT-In** | **Within 6 hours** of noticing a cyber incident, per the guidance supplied | Confirm the reporting channel and the list of reportable incidents in the official directions |
| **India: Data Protection Board of India** | On a personal data breach affecting users in India, as the Digital Personal Data Protection Act and its Rules require | Confirm the form and the time limits in the official Rules; the affected users are also told |
| **Canada: Office of the Privacy Commissioner** (and affected individuals) | When the breach creates a real risk of significant harm, as soon as feasible | Keep a record of every breach, including ones you decide not to report |
| **United States: state laws** | Each state has its own breach law, deadlines and thresholds; use the state of each affected user | Some states also require notifying the state attorney general; check each |

Quebec residents are not served at present (see the Terms); if data of a Quebec resident turns up in an incident,
treat it as a Canadian incident and get advice.

If a provider (Neon, Render, Cloudflare, Brevo, Google, Microsoft) is the source, use its own incident
notices as evidence and still notify your users.

## 6. After

- Fix the cause and add a test that fails without the fix.
- Update the incident record: timeline, data, users, who was told and when, what changed.
- Update the Privacy Notice or the subprocessor list if anything it says is no longer true.
