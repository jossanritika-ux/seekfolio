# Data retention schedule

> **DRAFT.** "Target" is what the public documents promise. "Today" is what the code does on 2026-12-21.
> Where they differ, the difference is a launch blocker, listed in the [checklist](launch-compliance-checklist.md).

| Data | Target retention | Today | What deletes it |
| --- | --- | --- | --- |
| Account (email, alert settings, timestamps) | Until you delete it, then 7 days, then erased | Matches. `DELETE /api/me` sets `deleted_at`; the purge runs after each crawl (`seekfolio.accounts.purge-after: P7D`) | `AccountPurgeService` |
| Profile, fit rules, saved jobs, applications, saved searches, alert log | Same as the account | Matches (cascade delete with the user) | purge |
| Google identity link | Same as the account | Matches | purge |
| **Sessions** (hash, user agent, times) | Expire after 30 days of non-use; deleted when expired | Matches: expired rows are deleted after each crawl and once a day (`accounts.CredentialCleanupService`), and on sign-out, account deletion and purge | cleanup job |
| **Sign-in tokens** (email, requester IP, hash, expiry) | Deleted 7 days after they expire or are used | Matches: rows expired or used more than 7 days ago (`seekfolio.accounts.cleanup.token-grace`) are deleted after each crawl and once a day, also for addresses that never became accounts, with the requester's IP address; the purge also removes the rows of a purged address | cleanup job |
| Technical and access logs (IP, time, path, status) | `[30]` days, then deleted | `[TO DECIDE AND SET: log rotation on the VPS and Caddy; India CERT-In may require 180 days for covered entities, ask counsel]` | log rotation |
| Backups | `[35]` days, then overwritten; a deleted account can persist in a backup until then and is not restored without being deleted again | `make db-backup` keeps the newest 10 dumps locally. `[Set the production schedule]` | backup rotation |
| **Emergency crawl requests** (the titles and places taken from your fit rules, status, boards fetched) | 30 days after they finish; deleted with the account | Matches (`accounts.cleanup.request-retention: P30D`; cascade delete with the user) | cleanup job, purge |
| Job postings (public data, not personal) | Open: while open. Closed: 60 days after closing, then deleted with the raw copy | Matches (`RetentionService`, `closed-days: 60`) | crawl-time purge |
| In-memory rate-limit counters, pending Google sign-ins | Minutes; never written to disk | Matches | restart or expiry |
| Support emails to us | `[2 years]` | n/a | manual |

**Legal holds.** If we are legally required to keep specific data (court order, investigation of abuse), we keep only what is
required and only as long as required.

**Deleting from the database does not touch** copies already emailed to you, your own downloads, or employers' systems.
