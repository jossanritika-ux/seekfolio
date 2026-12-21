# Task 10 report: signed-out login page

Built seekfolio-site/login.html from hero-prototype.html (hero-* files, assets/hero-*, portal-*, bubbles-* untouched; the page references hero-panel.js and the hero assets as they are). New: login.js, signed-out.js; api.js now installs the signed-out redirect. Tests: tools/login-page.test.mjs, login-dev.test.mjs, login-harness.mjs.

- Apple button, its CSS, apple-logo usage, the prototype note and the Terms/Privacy line are gone. No Terms/Privacy pages exist, so the line is omitted. Helper text: "Continuing with Google or email creates your account."
- Google: link to /api/auth/google; with script it probes with fetch(redirect: manual) first and shows a message on 404 (Google off), otherwise navigates.
- Email: fetch POST /api/auth/email JSON; 202 -> identical "Check your email" text; 429 -> "Try again in N seconds" from Retry-After; 400, other statuses and network errors have messages. Errors use .banner.warn.
- ?login=failed and ?login=expired messages. signed-out.js carries the `login` flag from `/?login=failed` to `/login.html?login=failed`.
- Signed-in (or dev-switch auto sign-in) visitor on login page is replaced to `/`.
- CSP meta identical to index.html; form-action stays 'none'; no CSP file changed.
- npm test: 134 pass, 0 fail. make check: exit 0.
