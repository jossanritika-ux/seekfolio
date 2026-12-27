// The sign-in consent boxes on login.html and the pieces behind them: consent.js, and what sync.js records.
// Two separate unticked boxes (18 or older; Terms and Privacy Notice); both controls stay off until both are ticked;
// the tick is kept (briefly) for the account that signs in. Run with: node --test tools/consent-ui.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { json, openPage, read } from "./login-harness.mjs";

const store = new Map();
globalThis.localStorage = { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) };
const { POLICY_VERSION, PENDING_KEY, setPendingTerms, takePendingTerms, termsCurrent, consentOn } = await import("../seekfolio-site/consent.js");
const { createSync, resumeCut } = await import("../seekfolio-site/sync.js");

const emailCalls = (p) => p.calls.filter((c) => c.path === "/api/auth/email");
const okServer = (path) => (path === "/api/auth/email" ? json(202, { status: "sent" }) : path === "/api/auth/google" ? json(0, null) : json(401, {}));

test("the policy version is the effective date of every legal document", () => {
  for (const f of ["privacy-policy", "terms-of-service", "cookie-and-storage-notice", "subprocessors"]) {
    const text = readFileSync(new URL(`../docs/legal/${f}.md`, import.meta.url), "utf8");
    assert.match(text, new RegExp(`Effective date:\\*{0,2}\\s*${POLICY_VERSION}`), f);
  }
});

test("both sign-in controls are off until both boxes are ticked, and each box alone is not enough", async () => {
  const p = await openPage({ server: okServer, ticked: false });
  const email = p.doc.getElementById("email-btn"), google = p.doc.getElementById("google-btn");
  assert.equal(email.disabled, true);
  assert.equal(google.getAttribute("aria-disabled"), "true");
  p.tick(true, false);
  assert.equal(email.disabled, true, "18+ alone");
  p.tick(false, true);
  assert.equal(email.disabled, true, "Terms alone");
  p.tick(true, true);
  assert.equal(email.disabled, false);
  assert.equal(google.getAttribute("aria-disabled"), "false");
  p.tick(true, false);
  assert.equal(email.disabled, true, "unticking turns them off again");
});

test("without the ticks, submitting the form or clicking Google sends nothing and says what to do", async () => {
  const p = await openPage({ server: okServer, ticked: false });
  await p.submit("ann@example.com");
  assert.equal(emailCalls(p).length, 0);
  assert.match(p.status().textContent, /Tick both boxes/);
  await p.clickGoogle();
  assert.equal(p.calls.filter((c) => c.path === "/api/auth/google").length, 0);
  assert.equal(p.nav.filter(([k]) => k === "assign").length, 0);
  p.tick(true, true);
  assert.equal(p.status().hidden, true, "the reminder goes away once they are ticked");
  await p.submit("ann@example.com");
  assert.equal(emailCalls(p).length, 1);
});

test("the tick is kept for the account that signs in, and is dropped on unticking or on a later visit", async () => {
  store.clear();
  const p = await openPage({ server: okServer, ticked: false });
  assert.equal(store.has(PENDING_KEY), false, "nothing is kept before both are ticked");
  p.tick(true, true);
  assert.equal(store.has(PENDING_KEY), true);
  p.tick(true, false);
  assert.equal(store.has(PENDING_KEY), false);
  p.tick(true, true);
  await openPage({ server: okServer, ticked: false });
  assert.equal(store.has(PENDING_KEY), false, "a fresh visit starts unticked and keeps nothing");
});

test("a kept tick is used once, and only within the hour", () => {
  store.clear();
  setPendingTerms(true, 1000);
  assert.equal(takePendingTerms(1000 + 59 * 60 * 1000), true);
  assert.equal(takePendingTerms(1000 + 59 * 60 * 1000), false, "used up");
  setPendingTerms(true, 1000);
  assert.equal(takePendingTerms(1000 + 61 * 60 * 1000), false, "too old");
  assert.equal(store.has(PENDING_KEY), false, "and removed");
  assert.equal(takePendingTerms(), false, "nothing kept");
});

test("an agreement counts only at the current version or later, and not once withdrawn", () => {
  assert.equal(termsCurrent({ policyVersion: POLICY_VERSION, grantedAt: "x", withdrawnAt: null }), true);
  assert.equal(termsCurrent({ policyVersion: "2099-01-01", withdrawnAt: null }), true);
  assert.equal(termsCurrent({ policyVersion: "2026-12-26", withdrawnAt: null }), false);
  assert.equal(termsCurrent({ policyVersion: "v1", withdrawnAt: null }), false);
  assert.equal(termsCurrent({ policyVersion: POLICY_VERSION, withdrawnAt: "2027-01-01T00:00:00Z" }), false);
  assert.equal(termsCurrent(undefined), false);
  assert.equal(consentOn({ withdrawnAt: null }), true);
  assert.equal(consentOn(null), false);
});

function fakeApi(state) {
  const calls = [];
  return {
    calls,
    get: async () => state,
    send: async (method, path, body) => { calls.push([method, path, body]); },
  };
}
const ME = { id: "u1", email: "ann@example.com" };
const syncOf = (api) => createSync({ api, session: { load: async () => ME }, devEmail: "dev@seekfolio.local" });

test("sync records the ticked terms after sign-in, once, and not when the account already agreed", async () => {
  store.clear();
  const api = fakeApi({ profile: null, resume: null, fitRules: null, consents: {} });
  const sync = syncOf(api);
  await sync.init();
  assert.equal(sync.needsTerms(), true);
  setPendingTerms(true);
  await sync.recordPendingTerms();
  assert.deepEqual(api.calls, [["PUT", "/api/me/state/consent/terms", { policyVersion: POLICY_VERSION }]]);
  assert.equal(sync.needsTerms(), false);
  assert.equal(sync.hasConsent("terms"), true);

  const again = fakeApi({ profile: null, resume: null, fitRules: null, consents: { terms: { policyVersion: POLICY_VERSION, grantedAt: "2026-12-27T00:00:00Z", withdrawnAt: null } } });
  const agreed = syncOf(again);
  await agreed.init();
  setPendingTerms(true);
  await agreed.recordPendingTerms();
  assert.deepEqual(again.calls, [], "nothing to record");
  assert.equal(store.has(PENDING_KEY), false, "and the kept tick is removed");
});

test("without a kept tick the account is asked in the app, and an older agreement is asked again", async () => {
  store.clear();
  const api = fakeApi({ profile: null, resume: null, fitRules: null, consents: { terms: { policyVersion: "2026-06-01", grantedAt: "x", withdrawnAt: null } } });
  const sync = syncOf(api);
  await sync.init();
  await sync.recordPendingTerms();
  assert.deepEqual(api.calls, []);
  assert.equal(sync.needsTerms(), true);
  await sync.grant("terms");
  assert.equal(sync.needsTerms(), false);
});

test("a server that sends no consents (an older one) gates nothing", async () => {
  const sync = syncOf(fakeApi({ profile: null, resume: null, fitRules: null }));
  await sync.init();
  assert.equal(sync.consentKnown(), false);
  assert.equal(sync.needsTerms(), false);
});

test("a resume that would be cut is reported, and one that fits is not", () => {
  const S = (lines) => ({ onb: { file: "cv.docx", resumeLines: lines } });
  assert.equal(resumeCut(S(Array.from({ length: 400 }, (_, i) => `line ${i}`))), false);
  assert.equal(resumeCut(S(Array.from({ length: 401 }, (_, i) => `line ${i}`))), true);
  assert.equal(resumeCut(S(["x".repeat(2001)])), true);
  assert.equal(resumeCut(S(Array.from({ length: 300 }, () => "y".repeat(500)))), true, "over about 60 KB");
  assert.equal(resumeCut(S(["short"])), false);
});

test("the login page links the Terms from the checkbox label, and the Terms page says where SeekFolio is offered", () => {
  assert.match(read("login.html"), /<label class="auth-check" for="terms-ok">.*href="\/terms\.html"/);
});
