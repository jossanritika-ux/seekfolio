// The signed-in "You're set" step before any live postings have loaded: a neutral line and a button to Jobs,
// no sample companies and no Gmail promise. Run with: node --test tools/onboarding-ready-empty.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, settle } from "./account-harness.mjs";

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: null, resume: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [], failedSources: [], fetchedAt: null }),
});
await import("../seekfolio-site/app.js");
await settle();

test("ready, signed in, nothing loaded: neutral line and a button to Jobs", async () => {
  location.hash = "#/onb/ready"; await settle();
  const t = $(".onb main").textContent;
  assert.match(t, /Your matches are ready on the Jobs page\./);
  assert.doesNotMatch(t, /Kestrel|Tidepool|Gmail|We found/);
  assert.ok($('.onb main [data-a="nav"][data-v="jobs"]'));
});
