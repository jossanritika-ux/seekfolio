# Data subject requests procedure (internal)

> **DRAFT.** Covers access, correction, deletion, portability, withdrawal of consent, complaints and grievances
> (US state laws, PIPEDA and Quebec Law 25, India DPDP and the IT Rules).

## Channels

1. **Self-service (preferred, instant).** Profile > Settings: alerts off, **Download my data** (`GET /api/me/export`),
   **Delete my account** (`DELETE /api/me`), Sign out.
2. **Email** to `privacy@[DOMAIN]` (all countries) or `grievance@[DOMAIN]` (India grievances). One monitored inbox, one named owner,
   and a named backup.

## Clock

| Step | Time |
| --- | --- |
| Acknowledge receipt | 3 business days (India grievance: `[7]` days) |
| Answer | **30 days** (extend once by up to 15 days if complex, telling the person why before day 30). Quebec: 30 days. India grievances: `[30]` days |
| Appeal (US states that require it) | Answer within 60 days |

## Verify the requester (without collecting more data than needed)

Write back **only to the account email**. Never act on a request from a different address for account data. Never ask for
government ID. For a deletion or export, the self-service tools already require a signed-in session, so email requests are
answered by replying with instructions, or by performing the action after the person confirms from the account address.
Authorized agents: ask for written permission from the account holder sent from the account address.

## Request types

- **Access / export:** run the export for the user (or send them to the button). The export holds the profile, fit rules, saved jobs,
  applications, searches and alert settings, and **no hashes**. India: also name the providers in
  [subprocessors.md](subprocessors.md) as "parties data is shared with".
- **Correction:** the user can edit it in the app; or edit the stored record on their request.
- **Deletion:** `DELETE /api/me` on their behalf only with their confirmation from the account address; the account is
  erased after 7 days (shorter on request if the purge is run by hand: `AccountPurgeService.purgeDueBefore`). Tell the
  person that backups roll off within `[35]` days.
- **Withdraw consent (alerts, or all):** set alerts to OFF; or delete the account.
- **Opt out of sale or sharing (California):** answer that we neither sell nor share.
- **Portability:** the export is JSON.
- **Nominate a representative (India):** record the nomination in the case file; honour it for requests on the person's behalf.
- **Complaint to a regulator:** give the right body: US state attorney general or FTC; OPC Canada, CAI Quebec, OIPC Alberta,
  OIPC British Columbia; Data Protection Board of India (after our grievance process).

## Log each request

Keep a private log: date received, requester (account id, not email, where possible), type, date answered, outcome, and any
refusal reason. Keep it `[3]` years (to prove we answered on time). It contains little personal data and is not part of the
product database.

## Refusals

Refuse or limit only for a reason the law allows (identity unverified, request manifestly unfounded or excessive, legal hold,
others' rights). Say which, and how to complain.
