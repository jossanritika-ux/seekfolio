# Subprocessors and service providers

> **DRAFT.** The providers marked `[TBD]` are undecided (see `docs/superpowers/specs/2026-12-20-seekfolio-accounts-design.md`).
> Update this page **before** a new provider receives personal data, and tell users when it changes materially.

| Provider | What it does | Personal data it can see | Location |
| --- | --- | --- | --- |
| `[VPS HOST, TBD]` | Runs the website, API and (possibly) database | Everything the app stores, unencrypted at the application layer | `[REGION]` |
| `[DATABASE HOST, TBD: on the VPS, Neon or Supabase]` | Stores accounts and saved state | Everything in the database | `[REGION]` |
| `[EMAIL PROVIDER, TBD: Amazon SES, Resend or Postmark]` | Delivers sign-in links and alerts | Recipient email address and the message (job titles, company names, links) | `[REGION]` |
| Google (Google LLC) | "Continue with Google" sign-in, only if you choose it | Google sees that you sign in to SeekFolio. We receive your verified email and stable Google ID. Google's own policy applies to its side | United States and other Google locations |
| Porkbun | Domain name registration and DNS | No user data. DNS queries only | United States |
| Caddy (our own web server software on the VPS) | Serves the site and terminates HTTPS | Network addresses in access logs | same as VPS |

**Not used:** advertising networks, analytics services, social-media pixels, payment processors, AI model providers.

**Not active (never switched on without updating this page and the Privacy Policy):** Hunter (verified-email lookup for
recruiters). It is disabled in configuration (`seekfolio.contacts.enabled=false`).

Each provider is bound by a contract (a data processing agreement or equivalent terms) that limits it to providing
the service to us and requires appropriate security. `[Sign and file the provider's DPA at purchase time.]`
