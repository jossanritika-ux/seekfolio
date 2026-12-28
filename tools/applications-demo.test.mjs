// The sample account (the local dev user) keeps its applications in this browser: marking applied and changing a
// status send nothing to /api/me/applications, and the sample story keeps its own dates.
// Run with: node --test tools/applications-demo.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, click, settle } from "./account-harness.mjs";

openApp();
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: null, saved: [], applications: [{ id: "00000000-0000-4000-8000-000000000001", jobId: "x", status: "Waiting", timeline: [] }] }),
});
await import("../seekfolio-site/app.js");
await settle();

const text = () => $("#app").textContent.replace(/\s+/g, " ");
const visit = async (h) => { location.hash = h; await settle(); };

test("sample account: mark applied and a status change make no application requests", async () => {
  await visit("#/job/northstar");
  await click($('[data-a="markapplied"]'));
  await click($('[data-a="confirmmark"]'));
  await visit("#/app/northstar-app");
  assert.match(text(), /TimelineDec 4Applied/, "the sample story's date");
  await click($('[data-a="ddtoggle"][data-v="appstatus"]'));
  await click($('[data-a="ddpick"][data-v="Interview"]'));
  assert.match(text(), /Status changed to Interview/);
  assert.equal(calls.filter((c) => c.path.startsWith("/api/me/applications")).length, 0);
  assert.doesNotMatch(text(), /Remove from Applied/);
});
