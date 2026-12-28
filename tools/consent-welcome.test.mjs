// The welcome screen's sign-in buttons for someone who is not signed in to a real account (here the dev user, who
// sees the same screen as the signed-out demo): two separate unticked boxes, buttons off until both are ticked.
// Run with: node --test tools/consent-welcome.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, $$, click, settle } from "./account-harness.mjs";

openApp();
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: null, saved: [], applications: [], consents: {} }),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/welcome"; await settle();

const boxes = () => $$('[data-a="agreeage"], [data-a="agreeterms"]');
const signIn = () => $$('[data-a="nav"][data-v="onb/resume"]');

test("the old 'By continuing you agree' line is gone; two separate unticked boxes take its place", () => {
  assert.doesNotMatch($("body").textContent, /By continuing you agree/);
  assert.deepEqual(boxes().map((b) => b.textContent.trim()), ["I am 18 or older", "I agree to the Terms and have read the Privacy Notice"]);
  assert.deepEqual(boxes().map((b) => b.getAttribute("aria-checked")), ["false", "false"]);
  assert.deepEqual($$(".onb-body a.link").map((a) => a.getAttribute("href")).filter((h) => h.endsWith(".html")), ["/terms.html", "/privacy.html"]);
});

test("the sign-in buttons stay off until both boxes are ticked", async () => {
  assert.equal(signIn().length, 2);
  assert.ok(signIn().every((b) => b.disabled));
  await click($('[data-a="agreeage"]'));
  assert.ok(signIn().every((b) => b.disabled), "18+ alone");
  await click($('[data-a="agreeage"]'));
  await click($('[data-a="agreeterms"]'));
  assert.ok(signIn().every((b) => b.disabled), "Terms alone");
  await click($('[data-a="agreeage"]'));
  assert.ok(signIn().every((b) => !b.disabled));
  await click(signIn()[0]);
  assert.equal(location.hash, "#/onb/resume");
});

test("a dev or signed-out visit stores nothing on the server by ticking", () => {
  assert.equal(calls.filter((c) => c.method !== "GET" && !/^\/api\/jobs\/(search|today)$/.test(c.path) /* reads, not writes */).length, 0);
});
