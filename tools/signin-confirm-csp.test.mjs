// The sign-in confirm page (GET /api/auth/email/verify) is the one page on this origin that submits a form,
// and it is served by the API rather than from seekfolio-site/. Three places therefore have to agree on its
// content policy, because each of them can override the others depending on how the page is reached:
//
//   accounts/AuthController.page()   the API's own response header
//   seekfolio-site/_headers          Cloudflare Pages, which also serves the API through functions/api/
//   Caddyfile                        the same-origin reverse proxy used in local development
//
// The site-wide policy in the last two says form-action 'none'. If either of them wins over the API's own
// header without this exception, the confirm button silently stops working — in production, where no test
// would see it. This test pins the three in step.
//
// Run with: node --test tools/signin-confirm-csp.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (f) => readFileSync(new URL(`../${f}`, import.meta.url), "utf8");
const PATH = "/api/auth/email/verify";

// The policy as a set of directives, so whitespace and ordering do not make this test brittle.
const directives = (policy) =>
  policy
    .split(";")
    .map((d) => d.trim().replace(/\s+/g, " "))
    .filter(Boolean)
    .sort();

// The _headers rule for the confirm page: the Content-Security-Policy line under that path's block.
function fromPagesHeaders() {
  const lines = read("seekfolio-site/_headers").split("\n");
  const start = lines.findIndex((l) => l.trim() === PATH);
  assert.ok(start >= 0, "_headers has no rule for the confirm page, so the site-wide form-action 'none' wins");
  for (const line of lines.slice(start + 1)) {
    if (!line.startsWith(" ") && !line.startsWith("\t")) break;
    const match = line.match(/^\s*Content-Security-Policy:\s*(.+?)\s*$/);
    if (match) return match[1];
  }
  throw new Error("the confirm page's _headers block sets no Content-Security-Policy");
}

// The Caddyfile exception: a matcher on the confirm page's path, then a header directive using it.
function fromCaddyfile() {
  const caddy = read("Caddyfile");
  const matcher = caddy.match(new RegExp(`@(\\w+) path ${PATH}\\b`));
  assert.ok(matcher, "the Caddyfile has no matcher for the confirm page");
  const header = caddy.match(new RegExp(`header @${matcher[1]} Content-Security-Policy "([^"]+)"`));
  assert.ok(header, "the Caddyfile matches the confirm page but sets no Content-Security-Policy");
  return header[1];
}

// The API's own header, as the Java source concatenates it.
function fromAuthController() {
  const java = read("seekfolio-api/src/main/java/design/seekfolio/accounts/AuthController.java");
  const call = java.match(/\.header\("Content-Security-Policy",([\s\S]*?)\)\n/);
  assert.ok(call, "AuthController sets no Content-Security-Policy on the sign-in pages");
  return [...call[1].matchAll(/"([^"]*)"/g)].map((m) => m[1]).join("");
}

test("the API, Cloudflare Pages and Caddy agree on the confirm page's content policy", () => {
  const api = directives(fromAuthController());
  assert.deepEqual(directives(fromPagesHeaders()), api, "seekfolio-site/_headers has drifted from the API");
  assert.deepEqual(directives(fromCaddyfile()), api, "the Caddyfile has drifted from the API");
});

test("that policy allows the form back to this origin and no script at all", () => {
  const policy = directives(fromAuthController());
  assert.ok(policy.includes("form-action 'self'"), "the confirm button must be able to post back here");
  assert.ok(policy.includes("default-src 'none'"), "nothing is fetched by default");
  assert.ok(policy.includes("frame-ancestors 'none'"), "the page may not be framed");
  assert.ok(!policy.some((d) => d.startsWith("script-src")), "the page has no script and may never gain one");
});

test("the site's own pages still forbid form submission outright", () => {
  const siteWide = read("seekfolio-site/_headers").split("\n")[1];
  assert.ok(siteWide.includes("form-action 'none'"), "the exception above must stay an exception");
});
