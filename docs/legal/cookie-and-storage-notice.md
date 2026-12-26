# Cookie and browser storage notice

**Effective date:** 2026-12-26 **Contact:** privacy@seekfolio.org

SeekFolio uses **one cookie**, and it is strictly necessary: it keeps you signed in. There are no advertising,
analytics or tracking cookies.

| Name | Purpose | Lifetime | Notes |
| --- | --- | --- | --- |
| `__Host-session` (on the live site) | Keeps you signed in. Holds a random identifier; the server stores only a one-way hash of it | Up to 30 days, extended while you use the site | `Secure`, `HttpOnly`, `SameSite=Lax`, no domain; not readable by page scripts |
| `__Host-google-state` | Ties a Google sign-in back to the browser that started it | A few minutes, only during Google sign-in | Same protections |

On a local test computer the cookie names are `seekfolio_session` and `seekfolio_google_state` (no `__Host-` prefix, plain HTTP).

**Browser storage.** The app also keeps your own settings and saved state (fit rules, filters, saved and opened jobs,
and similar) in your browser's local storage so the pages work quickly. This stays on your device until you clear it,
and nothing in it is read by anyone but you, except what you choose to copy to your account.

**Consent.** Because the cookie is strictly necessary to provide the service you asked for, laws in the United
States and Canada do not require a consent banner for it. **If anything non-essential is added later (analytics,
advertising, a third-party widget), this notice must change first and a consent choice must be added.** The page's
Content Security Policy blocks third-party scripts today, which is a technical guard against this happening by accident.

**Fonts and logos from Google.** The pages load fonts, and some company logos, from Google's servers. No cookie is
set by this, but Google does receive your network address and which page you are viewing when those files load. It is
disclosed here rather than removed; a content blocker will stop it without breaking the site.

**Control.** You can delete the cookie by signing out, or in your browser settings; you will then need to sign in again.
