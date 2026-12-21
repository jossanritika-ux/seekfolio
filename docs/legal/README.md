# SeekFolio legal and privacy documents (DRAFTS)

> **Status: working drafts for a lawyer to review. Not legal advice.** They were written from what the
> software actually does on 2026-12-21 (migrations V1 to V8, `docs/superpowers/specs/2026-12-20-seekfolio-accounts-design.md`).
> Laws change; the statements about specific laws reflect the author's knowledge and **must be verified
> by counsel for United States, Canada and India before launch**. Square-bracket items `[LIKE THIS]` are
> facts only the owner can supply.

## What is here

| File | Audience | Purpose |
| --- | --- | --- |
| [`privacy-policy.md`](privacy-policy.md) | public | What we collect, why, who gets it, retention, rights for US, Canada and India |
| [`terms-of-service.md`](terms-of-service.md) | public | The contract with users; job-content, no-guarantee and liability terms |
| [`cookie-and-storage-notice.md`](cookie-and-storage-notice.md) | public | The one session cookie and the browser storage the app uses |
| [`job-content-and-takedown-policy.md`](job-content-and-takedown-policy.md) | public | Where listings come from; how an employer asks for removal |
| [`subprocessors.md`](subprocessors.md) | public | The outside services that handle personal data |
| [`security-overview.md`](security-overview.md) | public | Plain-language security practices (all verifiable in the code) |
| [`data-retention-schedule.md`](data-retention-schedule.md) | public + internal | How long each kind of data is kept, and what deletes it |
| [`email-compliance.md`](email-compliance.md) | internal | CAN-SPAM, CASL, India: how sign-in links and alerts stay lawful |
| [`data-subject-requests-procedure.md`](data-subject-requests-procedure.md) | internal | How to answer access, correction, deletion and grievance requests |
| [`incident-response-and-breach-notification.md`](incident-response-and-breach-notification.md) | internal | What to do in a breach, with notification clocks per country |
| [`launch-compliance-checklist.md`](launch-compliance-checklist.md) | internal | Everything left to do before launch: legal, code and operational |

## How the documents map to the three launch countries

| Topic | United States | Canada | India |
| --- | --- | --- | --- |
| Main privacy law | No single federal law; state laws (California CCPA/CPRA, Virginia, Colorado, and others), FTC Act section 5 (deceptive practices) | PIPEDA; Quebec Law 25; Alberta and British Columbia PIPA | Digital Personal Data Protection Act 2023 and Rules 2025 (phased in); IT Act 2000 section 43A and SPDI Rules 2011 until replaced |
| Email rules | CAN-SPAM | CASL (consent, identification, unsubscribe) | IT Act, DPDP consent; TRAI rules apply to SMS, not email |
| Breach duty | All 50 states; clocks vary | PIPEDA "real risk of significant harm": report to the Commissioner and tell people | CERT-In: report within 6 hours; DPDP: tell the Board and each person |
| Minimum age used here | 18 | 18 | 18 (DPDP treats under 18 as a child needing a parent's consent) |
| Local contact | Postal address in commercial email | Privacy officer (Quebec: published) | Grievance officer (published) |

## Decisions the owner must make (they block the final text)

1. **The legal entity** that operates SeekFolio (name, country, registered address). A sole proprietor
   is possible, but personal liability and the privacy contact details follow from this choice.
2. **Governing law and courts** for the Terms (suggest the entity's home jurisdiction).
3. **The privacy contact and the India grievance officer**: a real person and a monitored mailbox
   (for example `privacy@seekfolio.org`); India requires the name and contact to be published.
4. **Mail provider, hosting provider and database host**: they appear in `subprocessors.md`.
5. **Whether to add French** (Quebec consumers) and Hindi or other languages later.
6. **Whether the paid verified-email feature (Hunter) will ever launch.** It processes other people's
   personal data (recruiters and hiring managers) and needs its own policy section before it is switched on.

## Keeping the documents true

Every statement describes current behavior. When the code changes what is collected, stored, shared or
kept, change the matching document in the same pull request. The checklist lists the code that each
statement depends on.
