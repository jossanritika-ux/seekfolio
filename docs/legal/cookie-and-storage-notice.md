# Cookie and browser storage notice

**Effective date:** 2026-12-27 **Contact:** privacy@seekfolio.org

SeekFolio uses **one strictly necessary cookie**: it keeps you signed in. There are no advertising cookies, and
nothing here follows you to other websites. There is also **one optional set of analytics cookies**, from
Microsoft Clarity, and they exist **only if you choose "Allow"** on the banner described under *Consent* below.

### Strictly necessary

| Name | Purpose | Lifetime | Notes |
| --- | --- | --- | --- |
| `__Host-session` (on the live site) | Keeps you signed in. Holds a random identifier; the server stores only a one-way hash of it | Up to 30 days, extended while you use the site | `Secure`, `HttpOnly`, `SameSite=Lax`, no domain; not readable by page scripts |
| `__Host-google-state` | Ties a Google sign-in back to the browser that started it | A few minutes, only during Google sign-in | Same protections |

### Optional, and off until you allow them: analytics

Microsoft Clarity shows which parts of a page people click and scroll to, and can replay a visit, so that
confusing pages can be found and fixed. Nothing from Microsoft is loaded, and none of these cookies exist, until
you choose "Allow".

| Name | Purpose | Lifetime | Notes |
| --- | --- | --- | --- |
| `_clck` | Holds the Clarity identifier for this browser, so repeat visits from the same browser are recognised | About a year | Set by seekfolio.org. A random value, never your name or email address |
| `_clsk` | Joins several page views into one recorded visit | About a day | Set by seekfolio.org |

When the Clarity script loads, Microsoft may also set cookies of its own on Microsoft's domains, named `CLID`,
`MUID`, `ANONCHK`, `MR` and `SM`. SeekFolio tells Clarity to deny advertising storage, so the advertising ones
should not be written, but they are Microsoft's to set and are listed here for completeness. Microsoft does not
publish exact lifetimes for any of them; the two figures above are what a browser shows, not a promise.

**What is recorded, and what is not.** Clicks, taps, scrolling, mouse movement, which pages you visit, your
screen size and browser, and an approximate region worked out from your network address. **Text you type is
hidden**: Clarity masks the contents of every input box, and the sign-in form is marked to be masked as well, so
the email address you type is not captured. Even so, please do not type anything you would not want recorded.

**Counting visits, without a cookie.** Separately from Clarity, the site's host (Cloudflare) counts page views
using a small script it adds to every page. It sets **no cookie**, stores nothing on your device and builds no
profile — it records only the page, the referring page, the browser and an approximate region, with no identifier
that could link one visit to another. Like any website host, Cloudflare does see the network address every request
comes from — that is how the web works, and it is how the approximate region is worked out — but it is not stored
against the count and nothing is written to your device. Because it sets no cookie and cannot recognise you from
one visit to the next, it is not part of the consent choice described below and it runs for everyone. A content
blocker stops it, and the site works normally without it.

On a local test computer the cookie names are `seekfolio_session` and `seekfolio_google_state` (no `__Host-` prefix, plain HTTP).

**Browser storage.** The app also keeps your own settings and saved state (fit rules, filters, saved and opened jobs,
and similar) in your browser's local storage so the pages work quickly. This stays on your device until you clear it,
and nothing in it is read by anyone but you, except what you choose to copy to your account.

**Your resume text is not kept here.** When you are signed in, the app does not keep the text lines of your resume
in browser storage; they are stored on your account (encrypted by the application) and read from it on each visit.
What stays in this browser is the rest of that saved state, including the profile details and skills you entered
and the name of the resume file; signing out removes those details, skills and the file name from it.

Two small entries are specific to sign-in. `seekfolio-terms-pending` is written when you tick both boxes on the
sign-in screen and is removed as soon as it has been used to record your agreement after you sign in, or after one
hour, or the next time you open the sign-in screen. `seekfolio-signed-in` only remembers that you have signed in
here, so the page can send you to the right place.

**Consent.** Because the sign-in cookie is strictly necessary to provide the service you asked for, laws in the
United States and Canada do not require a consent banner for it, and it is always on.

Analytics is different, and is **off until you turn it on**. On your first visit a small banner asks whether
SeekFolio may see how the page is used. Until you answer, no analytics script is loaded, no analytics cookie is
set, and nothing is sent to Microsoft.

- **"Allow"** records your choice in your browser's local storage, under the key `seekfolio-analytics-consent`,
  and loads Clarity from then on.
- **"No thanks"** records the refusal under the same key. Nothing is loaded, and the banner does not come back.
- **A Global Privacy Control signal** sent by your browser is treated as a refusal: the banner is not shown and
  Clarity is not loaded, even if you chose "Allow" on an earlier visit. SeekFolio does not change the choice stored
  in your browser, so if you turn the signal off, your stored choice applies again.

**Changing or withdrawing your choice.** Clear your browser's storage for seekfolio.org (in most browsers:
site settings, then "delete data" or "clear cookies and site data"). That removes the stored choice along with
the `_clck` and `_clsk` cookies, and the banner asks again on your next visit, so you can answer differently.

Be aware that this clears **everything** this site keeps on your device, not only the analytics choice: the
browser storage described above goes too, so your fit rules, filters, and saved and opened jobs are lost, and
you are signed out. Anything you copied to your account stays there and comes back when you sign in. If you
only want to stop the analytics and keep the rest, blocking `clarity.ms` in your browser or a content blocker
does that without touching your saved work.
You can also block `clarity.ms` in a content blocker, or turn on your browser's "do not track" and tracker
blocking, which will stop the script loading at all; the site works normally either way.

**Anything else non-essential added later** — advertising, a third-party widget — requires this notice to change
first and its own consent choice, exactly as analytics did. The page's Content Security Policy names every
outside host the browser is allowed to load, which is a technical guard against one appearing by accident.

**Fonts and logos from Google.** The pages load fonts, and some company logos, from Google's servers. No cookie is
set by this, but Google does receive your network address and which page you are viewing when those files load. It is
disclosed here rather than removed; a content blocker will stop it without breaking the site.

**Control.** You can delete the sign-in cookie by signing out, or in your browser settings; you will then need to
sign in again. The analytics cookies go when you clear site data, as described under *Consent*.
