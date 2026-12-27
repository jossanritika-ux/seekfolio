# Analytics and heatmaps: accounts to create, in order

Everything in the repository is already done. This page is the part that needs a browser and an
account, and it is written to be followed on a machine that can reach `seekfolio.org` — the owner's
usual laptop sits behind a corporate web filter that blocks the domain.

Two services, both free, doing two different jobs:

| | Cloudflare Web Analytics | Microsoft Clarity |
| --- | --- | --- |
| What it answers | How many visitors, from where, to which page | **Where they clicked, how far they scrolled, where they got stuck** |
| Heatmaps | No | **Yes** — click, scroll and area |
| Session recordings | No | Yes |
| Cookies | None | `_clck`, `_clsk` |
| Consent banner needed | No | **Yes** — and it is already built |
| Cost | Free | Free, with no paid tier to overflow into |

Cloudflare covers every visitor. Clarity covers only visitors who accept the banner. That is the
reason for running both: the traffic count stays honest even when most people decline.

## 1. Enable Cloudflare Web Analytics — do this FIRST

Order matters here. Cloudflare injects its beacon script into the site **on the next deployment**,
so enabling it before you deploy means one deploy instead of two.

1. Cloudflare dashboard → **Workers & Pages**.
2. Select the SeekFolio Pages project.
3. **Metrics** → under Web Analytics, select **Enable**.

No code, no snippet to paste. Cloudflare adds `beacon.min.js` itself.

> The site's Content Security Policy had to be widened to let that script run at all — without it the
> dashboard would say "enabled" and collect nothing, failing silently. That change is already in the
> build; this is only noted so nobody later "tidies" `static.cloudflareinsights.com` out of the policy.

## 2. Create the Microsoft Clarity project

1. Go to `clarity.microsoft.com` and sign in (a Microsoft, Google or Facebook account all work).
2. **New project**. Name it `SeekFolio`, website `seekfolio.org`, category whichever fits.
3. Clarity offers install methods — **ignore all of them**. Do not paste the snippet it shows you, and
   do not install any plugin. The site loads Clarity itself, behind the consent banner. Pasting
   Clarity's own snippet would load it for everyone with no consent and would be blocked by the
   policy anyway.
4. Open **Settings → Overview** and copy the **project ID** — a short string such as `abcd1234ef`.

## 3. Put the project ID into the site

In `seekfolio-site/analytics.js`, replace the placeholder:

```js
const CLARITY_PROJECT_ID = "REPLACE_WITH_CLARITY_PROJECT_ID";
```

with the real ID. That is the only edit.

The ID is **not a secret** — it ships inside the page's JavaScript and anyone can read it. It does not
belong in an environment variable, and it is safe to commit.

Until it is replaced, the guard in `analytics.js` keeps the whole feature dormant: no banner, no
network request, no storage write. That is deliberate, so local runs and the test suite stay quiet.

## 4. Deploy

```sh
sh tools/prepare-pages.sh
npx wrangler pages deploy dist --project-name <name>
```

## 5. Check it actually worked

From a phone on cellular, or any machine that is not behind a corporate filter:

1. Open `https://seekfolio.org/`. **The consent banner appears.**
2. Choose **decline**. Reload. The banner does not come back, and the browser's network panel shows
   no request to `clarity.ms`.
3. Clear site data, reload, and this time **accept**. A request to
   `https://www.clarity.ms/tag/<your-id>` appears and succeeds.
4. Open the browser console and confirm there are **no Content-Security-Policy violation errors**. A
   blocked script is the single most likely failure here, and it is silent apart from that console line.
5. In the Clarity dashboard, the session you just made appears within about an hour.
6. In Cloudflare's **Metrics** tab, the visit appears — including the one where you declined.

### The check that matters most

Clarity records sessions, and the sign-in page takes an email address.

Sign in on the live site, then open that recording in Clarity and **look at the email field**. It must
show as masked. If the address is legible in the replay, stop and say so — that is a privacy incident
in the making, not a cosmetic bug, and the fix is to raise the masking level before any real visitor
arrives.

## 6. What to expect, and when

- Cloudflare numbers start within minutes.
- Clarity recordings appear within about an hour of the first consenting visit.
- **Heatmaps need volume.** A handful of sessions is noise. Expect a few dozen before a click or
  scroll map says anything trustworthy.

### The limit worth knowing now

Heatmaps only cover pages visitors can actually reach. The Jobs view — filters, fit rules, the real
product — is behind sign-in, and sign-in is an email, so until a mail provider is chosen
(`infra-setup.md` section 9, decision 1) Clarity can only ever show the login page and the public
pages. If the goal is to see how designers use the job list, choosing the mail provider unblocks that,
not anything in the analytics setup.

## 7. Do not

- Do not paste Clarity's own install snippet anywhere. It loads without consent and breaks the policy.
- Do not add `'unsafe-inline'` to `script-src`, even though Microsoft's CSP documentation suggests it.
  The loader creates its script element programmatically precisely so that is unnecessary.
- Do not add `c.bing.com` to the policy. It is the Bing advertising tie-in and is not needed for
  heatmaps.
- Do not hand-edit `cookies.html`, `privacy.html` or `subprocessors.html`. They are generated from
  `docs/legal/*.md` and regenerated on every deploy; edits to the HTML are silently lost.
