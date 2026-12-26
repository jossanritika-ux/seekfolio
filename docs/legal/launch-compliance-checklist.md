# Launch compliance checklist (internal)

> Tracks what stands between the code on 2026-12-21 and a lawful launch in the United States, Canada and India.
> Items marked **CODE** are engineering tasks (some are new visible screens: owner approval first). **LEGAL** needs counsel.
> **OWNER** needs a decision or a fact. **OPS** is deployment work.

## A. Blockers

| # | Item | Type | Why |
| --- | --- | --- | --- |
| 1 | Name the legal entity, address, privacy contact and India **Grievance Officer**; fill every `[BRACKET]` | OWNER | Required by DPDP/IT Rules, Quebec Law 25, CAN-SPAM (postal address) |
| 2 | Counsel review of the Privacy Policy and Terms for US, Canada (including Quebec) and India | LEGAL | Drafts only |
| 3 | ~~**Publish** the Privacy Policy, Terms, Cookie notice, Takedown policy and Subprocessors as web pages and link them from the login page and the app footer~~ **DONE** | CODE | All five are generated from `docs/legal/*.md` by `tools/build-legal.mjs` and linked from the app footer; the login page links Terms and Privacy |
| 4 | **Consent statement on the login page** — **DONE for US/Canada**; India's itemised notice (what data, why, how to withdraw) in plain language is still outstanding | CODE | DPDP requires notice at or before collection. `login.html:387` carries "By continuing you agree to the Terms and Privacy Policy" with both links, directly beneath both sign-in paths. **Decision 2026-12-25 (owner delegated the call to the assistant): no blocking tick box** — the conspicuous adjacent notice is the pattern US and Canadian courts uphold, and a tick box would not satisfy DPDP's itemised notice, tracked separately in this row. Counsel may still require one; it is a small change |
| 5 | **Delete expired sessions and sign-in tokens** on a schedule (see retention schedule); today they stay forever, including emails and IPs of people who never made an account | CODE (backend, no UI) | Data minimisation and storage limitation (all three countries) |
| 6 | Alert email footer: postal address, reason for receiving, unsubscribe, settings link | CODE | CAN-SPAM, CASL |
| 7 | ~~Decide alert **opt-in** default (CASL wants express, recorded consent); keep consent timestamp~~ **DONE** | CODE + LEGAL | New accounts start with alerts OFF; choosing a frequency records `users.alert_consent_at`; the alert run never mails an OFF or no-consent user (migration V9). Counsel still reviews the wording |
| 8 | Choose hosting, database and mail providers; sign their DPAs; update `subprocessors.md` | OWNER + OPS | Controller-processor contracts. **Chosen 2026-12-25, not yet signed up:** Cloudflare Pages (static site), Render (API), Neon (database) — see `docs/deployment/free-tier-runbook.md`. Mail provider still open (Brevo fits the volume better than Resend). All three plus the mail provider are new **subprocessors** and must be added to `subprocessors.md`, and the Privacy Policy's `[COUNTRY / REGION]` of storage must name their regions before launch |
| 9 | Set log retention and backup retention; write the real numbers in the schedule | OPS | |
| 10 | Production mail: SPF, DKIM, DMARC at Porkbun | OPS | Deliverability and anti-spoofing |

## B. Before launch, not blockers

- Terms: governing law, courts, arbitration decision (US), liability cap; Quebec consumers' French-language right (Charter of the French
  language, Bill 96): a French version of the Terms and Privacy Policy is required to serve Quebec consumers `[LEGAL]`.
- A **Data Protection Impact Assessment**-style note for the resume parsing feature, even though not mandatory outside large
  data fiduciaries in India `[LEGAL]`. Quebec requires a privacy impact assessment before transferring personal information outside Quebec.
- `security.txt` and the `security@` mailbox `[OPS]`; breach contacts filled in `[OWNER]`.
- Confirm the **18+ age gate** is acceptable. If users under 18 are wanted (students, interns), India needs verifiable parental
  consent and bans tracking and targeted ads to children; COPPA applies in the US under 13 `[OWNER + LEGAL]`.
- The Terms of the job boards and of large employers (Workday tenants, Greenhouse, Lever, Ashby) and legal view of collecting public pages in each
  country; publish the takedown address `[LEGAL]`.
- Confirm no third-party scripts, analytics or fonts load that leak the visitor's address: the pages load **Google Fonts** (`fonts.googleapis.com`,
  `fonts.gstatic.com`, in the CSP and in `login.html`). That sends visitors' IPs to Google. Either self-host the fonts (preferred, no visual change)
  or list Google as a recipient `[CODE or LEGAL]`. Also the logo images load from `https://www.google.com` / `*.gstatic.com` favicon services (CSP `img-src`),
  which tells Google which companies a user is viewing `[CODE: fetch logos server-side or self-host]`.
- India DPDP phase-in dates, consent-manager rules and the Board's procedures: re-check on the launch date `[LEGAL]`.
- If the paid verified-email lookup (Hunter) is ever enabled: new section in the Privacy Policy, subprocessor entry, lawful basis for recruiters' data,
  and an opt-out for the named person `[LEGAL + CODE]`.
- Staff and contractors with access: written confidentiality, least-privilege accounts, 2-factor authentication on the VPS, mail, Porkbun and Google accounts `[OPS]`.

## C. What already helps (verified in code)

No passwords stored; secrets hashed; sessions and tokens expire; CSRF protection; per-user data isolation tests; log-hygiene tests; no analytics;
resume file never stored; export and delete endpoints exist and are tested; unsubscribe headers exist; retention for job postings exists;
polite, allow-listed crawler honouring `robots.txt`; the rate limiter.

## D. Review calendar

Re-read every document and this list: before launch, at each new provider or data type, and every 6 months.
