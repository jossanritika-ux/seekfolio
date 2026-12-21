# Cookie and browser storage notice

> **DRAFT for legal review.** Facts below come from the code (`accounts` session cookie, `seekfolio-site/*.js`).

SeekFolio uses **one cookie**, and it is strictly necessary: it keeps you signed in. We do not use advertising,
analytics or tracking cookies.

| Name | Purpose | Lifetime | Notes |
| --- | --- | --- | --- |
| `__Host-session` (on the live site) | Keeps you signed in. Holds a random identifier; the server stores only a one-way hash of it | Up to 30 days, extended while you use the site | `Secure`, `HttpOnly`, `SameSite=Lax`, no domain; not readable by page scripts |
| `__Host-google-state` | Ties a Google sign-in back to the browser that started it | A few minutes, only during Google sign-in | Same protections |

On a local test computer the cookie names are `seekfolio_session` and `seekfolio_google_state` (no `__Host-` prefix, plain HTTP).

**Browser storage.** The app also keeps your own settings and saved state (fit rules, filters, saved and opened jobs,
and similar) in your browser's local storage so the pages work quickly. This stays on your device until you clear it,
and nothing in it is read by anyone but you, except what you choose to copy to your account.

**Consent.** Because the cookie is strictly necessary to provide the service you asked for, laws in the United States,
Canada and India do not require a consent banner for it. **If anything non-essential is added later (analytics,
advertising, a third-party widget), this notice must change first and a consent choice must be added.** The page's
Content Security Policy blocks third-party scripts today, which is a technical guard against this happening by accident.

**Control.** You can delete the cookie by signing out, or in your browser settings; you will then need to sign in again.
