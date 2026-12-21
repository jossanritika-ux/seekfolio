// The dev sign-in user (dev@seekfolio.local) is exempt from required onboarding and from the fit-rules sync:
// the app behaves as before. Run with: node --test tools/onboarding-gate-dev.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, $$, click, tick, settle, sent } from "./account-harness.mjs";

openApp();
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: null, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

test("the dev user is not sent to onboarding and keeps Save and finish later", async () => {
  assert.equal(location.hash, "#/today");
  for (const h of ["#/jobs", "#/profile/fit"]) { location.hash = h; await settle(); assert.equal(location.hash, h); }
  location.hash = "#/onb/rules"; await settle();
  assert.match($("body").textContent, /Save and finish later/);
});

test("the dev user's rule edits and onboarding never reach the server", async () => {
  await click($$('[data-a="title"]')[2]);
  await click($('[data-a="nav"][data-v="onb/finding"]'));
  await tick(1300);
  assert.equal(calls.some((c) => c.method === "PUT" && c.path.startsWith("/api/me/state")), false);
});
