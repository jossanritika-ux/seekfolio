# Incident response and breach notification (internal)

> **DRAFT for legal review.** Notification clocks are the author's understanding; **counsel must confirm the current rules**
> in each place where affected users live. When in doubt, notify early.

## What is an incident

Any event that may expose, change or destroy personal data or stop the service: leaked database or backup, stolen credentials or
API keys, a vulnerability exploited, a misdirected email, a lost laptop with the database or `.env`, a compromised provider account.

## First hour

1. **Contain.** Revoke the stolen credential; rotate `SEEKFOLIO_DB_PASSWORD`, mail credentials, `SEEKFOLIO_UNSUBSCRIBE_SECRET`,
   Google client secret as relevant; end all sessions (`DELETE FROM sessions` stops everyone, who then sign in again); block the
   source at the firewall; take the service down if needed.
2. **Preserve evidence.** Copy logs and the affected backup before changing anything else. Write a timeline as you go (who, what, when).
3. **Name an incident lead** (the owner, until there is a team).

## Assess within 24 hours

What data (emails, profiles, applications, IPs)? How many people, and in which countries? Was it encrypted or hashed? (Session and sign-in
tokens are stored only as hashes; emails and profile text are not encrypted at the application layer.) Is it still happening? Could it hurt
people (identity theft, fraud, phishing, harassment, job-search exposure to a current employer)?

## Notification clocks (verify with counsel)

| Where | Who to tell | When |
| --- | --- | --- |
| **India** | **CERT-In** (incident@cert-in.org.in) for listed incident types | **within 6 hours** of noticing |
| India (DPDP Act and Rules) | The **Data Protection Board** and each affected person | Without delay to the person; to the Board promptly and in detail within the period the Rules set (72 hours for the detailed report, per the 2025 Rules; verify) |
| **Canada (PIPEDA)** | Office of the Privacy Commissioner, affected individuals, and others who can reduce harm | **As soon as feasible** after finding a breach that creates a **real risk of significant harm**; keep a breach record for **24 months** whether or not reported. Quebec: also the CAI and the person if there is a "risk of serious injury" |
| **United States** | Affected residents; usually the state attorney general above a threshold; sometimes credit bureaus | All 50 states have a law; clocks range from "without unreasonable delay" to **30 or 45 days** (e.g. Colorado 30 days, Florida 30 days, many 45–60 days). California requires notice "in the most expedient time possible" and AG notice if more than 500 residents. FTC Act applies to misleading statements |
| Providers | Hosting, mail and database providers if their systems are involved; they may have their own duties to us | Immediately |

If people in several places are affected, follow the **strictest** clock.

## The notice to people

Plain words: what happened and when; what data; what we did; what they should do (for example, treat unexpected sign-in emails as
phishing; nothing to change because there are no passwords); how to reach us; what we will do to prevent it again. Never include a
live link that signs someone in. Send from `security@[DOMAIN]` and also show an in-app banner after sign-in.

## After

Fix the root cause; write a short post-incident review (no blame); update tests and these documents; keep the record
(`[2]` years; Canada requires 24 months). Do not delete evidence that regulators may ask for.

## Contacts to fill in before launch

Incident lead and backup: `[ ]`. Counsel: `[ ]`. Hosting support: `[ ]`. Mail provider abuse contact: `[ ]`. Regulator contacts as above.
