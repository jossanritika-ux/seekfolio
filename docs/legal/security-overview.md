# Security overview

> **DRAFT.** Every item is something the code or configuration does today (verified against the repository on 2026-12-21).
> Do not add a claim here that the code does not back. Statements marked `[TO VERIFY]` depend on the live deployment.

- **Encryption in transit.** The live site is served only over HTTPS. `[TO VERIFY: HSTS and certificate renewal on the VPS.]`
- **No passwords.** Sign-in is by a single-use emailed link (valid 15 minutes) or Google. Sign-in links and session
  identifiers are 256-bit random values and are stored only as SHA-256 hashes; compared in constant time.
- **Sessions.** `HttpOnly`, `Secure`, `SameSite=Lax` cookie; a fresh session id on each sign-in; 30-day sliding expiry; sign out
  and "delete account" end sessions at once.
- **Cross-site request protection.** Every change to your data needs a secret header that other sites cannot set.
- **Abuse limits.** Rate limits per address on sign-in requests and on data requests; sign-in emails per address per hour
  are capped; the response to a sign-in request does not reveal whether an address has an account.
- **Data isolation.** Every query is scoped to the signed-in user; tests check that one user can never read or change another's data.
- **Injection and output safety.** Database access uses parameterised queries only (enforced by tests); a strict Content
  Security Policy blocks third-party scripts; pages escape user-provided text.
- **Logs.** Logs never contain sign-in tokens, session ids, full email addresses or profile content (enforced by tests).
- **Network exposure.** The application listens only on the server's loopback address; only the web server is public.
  `[TO VERIFY: firewall allows only 22 (restricted), 80, 443.]`
- **Outbound requests.** The job collector reaches only an allow-list of job-board hosts, checks that each resolves to a
  public address, re-checks every redirect, and obeys `robots.txt` (prevents the server being used to reach internal systems).
- **Secrets.** Kept in environment variables or a secret store, never in the repository; a commit hook blocks accidental commits.
- **Backups.** `[TO VERIFY: backup schedule, encryption and retention for the production database.]`
- **Dependencies.** Versions are pinned and scanned for known vulnerabilities (`make audit`) `[TO VERIFY: run before each release]`.
- **Reporting a vulnerability.** Write to `security@[DOMAIN]`. Please give us a reasonable time to fix before disclosure; we will not
  take action against good-faith research that avoids other users' data and service disruption. `[Publish /.well-known/security.txt.]`
