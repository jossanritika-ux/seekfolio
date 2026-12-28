// Tests for the signed-out login page (accounts Task 10): seekfolio-site/login.html + login.js,
// and the redirect a signed-out visitor gets from the app pages (signed-out.js).
// Run with: node --test tools/login-page.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
//
// login-harness.mjs opens the real page against a scripted fake server. The dev sign-in switch has
// its own file (login-dev.test.mjs) because api.js tries it only once per page load, per process.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { JSDOM } from "jsdom";

const cspOf = (html) => html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]*)"/)?.[1];

import { SITE, read, LOGIN_HTML, json, openPage } from "./login-harness.mjs";
const { loginUrl, installSignedOutRedirect } = await import("../seekfolio-site/signed-out.js");

const emailCalls = (p) => p.calls.filter((c) => c.path === "/api/auth/email");

test("a sent link shows the check-your-email state, with the same words for any address", async () => {
  const server = (path) => (path === "/api/auth/email" ? json(202, { status: "sent" }) : json(401, {}));
  const a = await openPage({ server });
  await a.submit("known@example.com");
  const first = a.status().textContent;
  assert.match(first, /Check your email/);
  assert.equal(a.status().hidden, false);
  assert.ok(!a.status().classList.contains("warn"), "success is not styled as an error");

  const b = await openPage({ server });
  await b.submit("nobody-has-this@example.org");
  assert.equal(b.status().textContent, first);

  const call = emailCalls(a)[0];
  assert.equal(call.init.method, "POST");
  assert.equal(call.init.headers["Content-Type"], "application/json");
  assert.equal(call.init.body, JSON.stringify({ email: "known@example.com" }));
  assert.equal(call.init.credentials, "same-origin");
});

test("a 429 says how many seconds to wait, from Retry-After", async () => {
  const p = await openPage({ server: (path) => (path === "/api/auth/email" ? json(429, { error: "rate_limited" }, { "Retry-After": "42" }) : json(401, {})) });
  await p.submit("a@example.com");
  assert.match(p.status().textContent, /Try again in 42 seconds/);
  assert.ok(p.status().classList.contains("warn"));
  assert.equal(p.doc.getElementById("email-btn").disabled, false, "the button comes back so the visitor can retry");
});

test("a network error shows a message and does not throw", async () => {
  const p = await openPage({ server: (path) => { if (path === "/api/auth/email") throw new TypeError("network"); return json(401, {}); } });
  await p.submit("a@example.com");
  assert.match(p.status().textContent, /Could not reach SeekFolio/);
  assert.ok(p.status().classList.contains("warn"));
});

test("an empty or malformed address is refused before any request", async () => {
  const p = await openPage();
  await p.submit("not an address");
  assert.match(p.status().textContent, /valid email/);
  assert.equal(emailCalls(p).length, 0);
});

test("the Google button is a link to /api/auth/google, and navigates there", async () => {
  const p = await openPage({ server: (path) => (path === "/api/auth/google" ? json(0, null) : json(401, {})) });
  assert.equal(p.doc.getElementById("google-btn").getAttribute("href"), "/api/auth/google");
  await p.clickGoogle();
  assert.deepEqual(p.nav.at(-1), ["assign", "/api/auth/google"]);
});

test("when Google sign-in is off (404) a short message shows and nothing navigates", async () => {
  const p = await openPage({ server: (path) => (path === "/api/auth/google" ? json(404, { error: "not_found" }) : json(401, {})) });
  await p.clickGoogle();
  assert.match(p.status().textContent, /Google sign-in is not available/);
  assert.equal(p.nav.filter(([k]) => k === "assign").length, 0);
});

test("?login=failed shows 'Sign-in did not work, try again'; ?login=expired names the link", async () => {
  const failed = await openPage({ search: "?login=failed" });
  assert.match(failed.status().textContent, /Sign-in did not work, try again/);
  assert.equal(failed.status().hidden, false);
  assert.ok(failed.status().classList.contains("warn"));
  const expired = await openPage({ search: "?login=expired" });
  assert.match(expired.status().textContent, /expired/);
  const plain = await openPage();
  assert.equal(plain.status().hidden, true);
});

test("a signed-in visitor opening the login page is sent to /", async () => {
  const p = await openPage({ server: (path) => (path === "/api/me" ? json(200, { id: "u1", email: "a@b.c", csrf: "t" }) : json(401, {})) });
  assert.deepEqual(p.nav.at(-1), ["replace", "/"]);
});

test("a signed-out visitor stays on the login page when the dev sign-in switch is off", async () => {
  const p = await openPage({ server: (path) => (path === "/api/auth/dev" ? json(404, {}) : json(401, {})) });
  assert.equal(p.nav.length, 0);
});

test("a signed-out visitor on an app page is sent to the login page, carrying ?login=failed", () => {
  const fire = (loc) => {
    let handler;
    installSignedOutRedirect({ setSignedOutHandler: (f) => { handler = f; } }, loc);
    handler();
  };
  const seen = [];
  fire({ pathname: "/", search: "", replace: (u) => seen.push(u) });
  fire({ pathname: "/", search: "?login=failed", replace: (u) => seen.push(u) });
  fire({ pathname: "/company.html", search: "?c=x&login=<script>", replace: (u) => seen.push(u) });
  fire({ pathname: "/login.html", search: "", replace: (u) => seen.push(u) });
  assert.deepEqual(seen, ["/login.html", "/login.html?login=failed", "/login.html"]);
  assert.equal(loginUrl("?login=expired"), "/login.html?login=expired");
});

test("login.html has no Apple button, stand-in or prototype wording", () => {
  assert.ok(!/apple/i.test(LOGIN_HTML.replace(/\/\*[\s\S]*?\*\//g, "").replace(/<!--[\s\S]*?-->/g, "")), "no Apple in the markup or CSS");
  assert.ok(!/apple-logo/.test(LOGIN_HTML));
  assert.ok(!/stand-in|inert|Prototype note/i.test(LOGIN_HTML));
  assert.match(LOGIN_HTML, /Continuing with Google or email creates your account/);
});

test("on the hosted site the sign-in page keeps its own headline and says nothing about a demo", async () => {
  const html = new JSDOM(LOGIN_HTML).window.document;
  const p = await openPage({ hostname: "seekfolio.org", search: "?preview=1" });
  for (const sel of [".eyebrow.brand", ".hero-title", ".hero-sub"]) {
    assert.equal(p.doc.querySelector(sel).textContent, html.querySelector(sel).textContent, sel);
  }
  assert.doesNotMatch(p.doc.body.textContent, /demo|simulate/i);
  // Google sign-in is not configured there yet (demo.js HOSTED_GOOGLE_SIGN_IN), so only email is offered.
  assert.equal(p.doc.getElementById("google-btn").style.display, "none");
});

test("the email field has a label, the status is a live region, and the form is submitted by script only", () => {
  const doc = new JSDOM(LOGIN_HTML).window.document;
  assert.equal(doc.querySelector('label[for="email"]')?.textContent.trim(), "Email address");
  assert.equal(doc.getElementById("auth-status").getAttribute("aria-live"), "polite");
  assert.equal(doc.getElementById("email-form").hasAttribute("action"), false);
  assert.equal(doc.querySelector('script[type="module"]').getAttribute("src"), "login.js");
});

test("the CSP meta in login.html matches index.html, the Caddyfile and _headers", () => {
  const meta = cspOf(LOGIN_HTML);
  assert.ok(meta);
  assert.equal(meta, cspOf(read("index.html")));
  const caddy = readFileSync(new URL("../Caddyfile", SITE), "utf8").match(/Content-Security-Policy "([^"]*)"/)[1];
  const headers = read("_headers").match(/Content-Security-Policy: (.*)/)[1];
  assert.equal(caddy, headers, "Caddyfile and _headers carry the same policy");
  // The meta cannot carry frame-ancestors (browsers ignore it there); every other directive must match.
  assert.equal(caddy.replace(/; frame-ancestors 'none'$/, ""), meta);
  assert.match(meta, /form-action 'none'/);

  // The exact policy, directive by directive, so no host can be widened or slipped in unnoticed.
  // Two third-party script origins, and no 'unsafe-inline' for either, however their own docs write it:
  //   clarity.ms                     Microsoft Clarity, fetched by src from seekfolio-site/analytics.js,
  //                                  and only once the visitor has consented.
  //   static.cloudflareinsights.com  Cloudflare Web Analytics. Cloudflare Pages injects the beacon at
  //                                  deploy time, so nothing in this repository loads it; it is
  //                                  cookieless and posts to cloudflareinsights.com/cdn-cgi/rum, so
  //                                  that host has to be in connect-src.
  const directives = Object.fromEntries(meta.split(";").map((d) => {
    const [name, ...values] = d.trim().split(/\s+/);
    return [name, values];
  }));
  assert.deepEqual(directives, {
    "default-src": ["'self'"],
    "script-src": ["'self'", "https://www.clarity.ms", "https://*.clarity.ms", "https://static.cloudflareinsights.com"],
    "style-src": ["'self'", "'unsafe-inline'", "https://fonts.googleapis.com"],
    "font-src": ["https://fonts.gstatic.com"],
    "img-src": ["'self'", "data:", "https://www.google.com", "https://*.gstatic.com", "https://*.clarity.ms"],
    "connect-src": ["'self'", "https://*.clarity.ms", "https://cloudflareinsights.com"],
    "object-src": ["'none'"],
    "base-uri": ["'none'"],
    "form-action": ["'none'"],
  });
});

test("company.html keeps its extra board hosts and is otherwise the same policy", () => {
  const connectOf = (html) => cspOf(html).match(/connect-src ([^;]*)/)[1].trim().split(/\s+/);
  assert.deepEqual(connectOf(read("company.html")), [
    "'self'",
    "https://boards-api.greenhouse.io",
    "https://api.ashbyhq.com",
    "https://api.lever.co",
    "https://*.clarity.ms",
    "https://cloudflareinsights.com",
  ]);
  // Every directive but connect-src is byte-identical to index.html's.
  const strip = (html) => cspOf(html).replace(/connect-src [^;]*/, "connect-src");
  assert.equal(strip(read("company.html")), strip(read("index.html")));
});

// Clarity records the page URL, and data-clarity-mask cannot hide a URL. The address therefore has to
// travel in the request body only: never in a request path, a query string, or a navigation.
test("the entered address never appears in a URL, a request path or a navigation", async () => {
  const address = "someone.private@example.com";
  const server = (path) => (path === "/api/auth/email" ? json(202, { status: "sent" }) : json(401, {}));
  const p = await openPage({ server });
  await p.submit(address);
  const seen = [...p.calls.map((c) => String(c.path)), ...p.nav.map(String)];
  for (const url of seen) {
    assert.ok(!url.includes(address) && !url.includes(encodeURIComponent(address)), `address leaked into: ${url}`);
  }
  assert.equal(emailCalls(p).length, 1, "the sign-in request was made");
  assert.ok(String(emailCalls(p)[0].init.body).includes(address), "the address is carried in the body");
  assert.equal(new URL(emailCalls(p)[0].path, "https://seekfolio.org").search, "", "no query string on the sign-in request");
});
