# Email compliance (internal)

> **DRAFT for legal review.** Applies to what `accounts` sends: sign-in links and job alerts.

## Message types

| Message | Type | Why it is sent |
| --- | --- | --- |
| Sign-in link | **Transactional** (requested by the recipient) | They asked for it on the login page |
| Job alert | Treat as **commercial** to be safe, although the user asked for it | The user turned alerts on and picked the frequency; each message advertises employers' jobs |
| Account or policy notices | Transactional | Required to run the service |

We send **no marketing email**. Adding any (newsletters, promotions) needs a new consent screen and a legal review.

## United States: CAN-SPAM

Applies to commercial email (treat alerts as covered). Required in every alert: accurate From/Subject/headers; no deceptive
subject; identify it as a message the user requested; **our valid physical postal address**; a clear, free **unsubscribe**
that works for at least 30 days after sending and is honoured within **10 business days** (ours is immediate, one click,
no login: `GET /api/alerts/unsubscribe?token=...`); no sale or transfer of the address. Penalties apply per email.

## Canada: CASL

Applies to commercial electronic messages to recipients in Canada (even when sent from elsewhere).
- **Consent:** express consent, recorded. Turning alerts on (default Daily when a user has a saved search) must be an
  **opt-in the user can see**. `[CODE CHECK: today default is DAILY; confirm the Settings screen and the first-time flow make
  the opt-in explicit, and that alert emails only go to users who have at least one saved search. If counsel prefers,
  default alerts to OFF until the user switches them on.]` Keep proof of consent (the account's alert setting and timestamp).
- **Identification:** sender name, postal address, and a working contact in every message.
- **Unsubscribe:** free, easy, processed within **10 business days** (ours immediate).
- Sign-in links are not commercial messages (requested transactional content).

## India

No dedicated email-marketing statute; the **DPDP Act** consent rules apply to processing the address for alerts: consent must be
free, specific, informed and withdrawable as easily as it was given (our unsubscribe and the Settings toggle do this). Do not email
people who did not request it.

## Headers and deliverability (also a legal-quality control)

- `List-Unsubscribe` and `List-Unsubscribe-Post: List-Unsubscribe=One-Click` on every alert (built, tested).
- SPF, DKIM, DMARC set at Porkbun (see `seekfolio-api/README.md`, "Mail").
- Gmail and Yahoo bulk-sender rules: spam complaint rate below 0.3%; unsubscribe honoured within 2 days.
- **Known gap:** the unsubscribe link changes state on a plain `GET`; mail scanners that prefetch links can unsubscribe a user by
  accident. Fixing needs a confirm page (a new screen; owner approval). Until then, scanners may cause false unsubscribes
  (annoying, not unlawful).

## Required code before launch

Alert email footer with: our name, **postal address** (`[ADDRESS]`), the reason the user is getting it, the unsubscribe link,
and a link to settings. Check `AlertComposer`.
