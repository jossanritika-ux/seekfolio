// A new account that ticked both boxes on the sign-in page: the tick is kept in this browser for one sign-in, and the
// app records it as the account's agreement to the Terms before drawing anything, so no update notice appears.
// Run with: node --test tools/consent-signin.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, settle, sent } from "./account-harness.mjs";

openApp({ legacy: { blank: true } });
localStorage.setItem("seekfolio-terms-pending", String(Date.now()));
const consents = {};
server.handle = standardServer({
  "GET /api/me/state": () => json(200, { profile: null, resume: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [], consents: { ...consents } }),
  "PUT /api/me/state/consent/terms": (init) => { consents.terms = { policyVersion: JSON.parse(init.body).policyVersion, grantedAt: new Date().toISOString(), withdrawnAt: null }; return json(204, null); },
});
await import("../seekfolio-site/app.js");
await settle();

test("the kept tick is recorded once as the Terms consent at the current version, and the notice never shows", () => {
  assert.deepEqual(sent("PUT", "/api/me/state/consent/terms").map((c) => JSON.parse(c.body)), [{ policyVersion: "2026-12-27" }]);
  assert.equal($('[aria-labelledby="terms-notice-title"]'), null);
  assert.equal(localStorage.getItem("seekfolio-terms-pending"), null, "and it is used up");
});
