// The dev sign-in user keeps today's sample data and screens exactly (demand-crawl Task 8): each screen's text
// equals the text recorded from the app before the empty states were added (tools/fixtures/dev-screens.json).
// Run with: node --test tools/empty-states-dev.test.mjs. To re-record after an intended change to a sample
// screen: RECORD_SCREENS=1 node tools/empty-states-dev.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { openApp, server, standardServer, json, $, click, settle } from "./account-harness.mjs";

const FILE = new URL("./fixtures/dev-screens.json", import.meta.url);
const SCREENS = ["#/today", "#/applied", "#/app/lumen", "#/profile/resume", "#/profile/accounts", "#/profile/settings", "#/onb/ready"];

openApp();
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: null, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

const text = () => $("#app").textContent.replace(/\s+/g, " ");
const seen = {};
for (const h of SCREENS) { location.hash = h; await settle(); seen[h] = text(); }
await click($('[data-a="demo"]'));
seen.demo = text();

if (process.env.RECORD_SCREENS) { writeFileSync(FILE, JSON.stringify(seen, null, 1) + "\n"); process.exit(0); }
const expected = JSON.parse(readFileSync(FILE, "utf8"));

for (const [h, want] of Object.entries(expected)) {
  test(`dev user, ${h}: text is unchanged`, () => assert.equal(seen[h], want));
}
test("dev user still sees the sample person, applications and stats", () => {
  assert.match(seen["#/today"], /Good morning, Ritika/);
  assert.match(seen["#/today"], /2 replies · 1 interview/);
  assert.match(seen["#/applied"], /6 applications/);
  assert.match(seen.demo, /People, resume and history are sample data\./);
});
test("the sample data says so in one line, with a link to sign in", () => {
  for (const h of SCREENS) assert.match(seen[h], /^You’re looking at sample data\. Sign in to use your own resume and real matches\./, h);
  assert.equal($('#app > p[role="note"] a').getAttribute("href"), "/login.html");
  assert.doesNotMatch(Object.values(seen).join(" "), /Demo:/);
});
