// The signed-in Jobs page asks the server for one filtered page instead of downloading the whole list.
// Run with: node --test tools/jobs-paging.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, click, settle } from "./account-harness.mjs";

const bodies = () => calls.filter((c) => c.path === "/api/jobs/search").map((c) => JSON.parse(c.body));
const posting = (i) => ({ id: "p" + i, company: "Acme", title: "Designer " + i, location: "Remote", workplace: "", foreign: false, posted: "2026-12-01", url: "", signals: { yearsRequired: null, skills: [], sponsorship: null }, salary: null, pay: null, logoDomain: null });
openApp();
server.handle = standardServer({
  "POST /api/jobs/search": (init) => {
    const { page } = JSON.parse(init.body);
    return json(200, { fetchedAt: null, boardCount: 60, failedSources: [], total: 25, page, jobs: [posting(page * 10)] });
  },
  "GET /api/jobs/places": () => json(200, { places: [{ country: "IN", region: null, city: null }] }),
});
location.hash = "#/jobs";
await import("../seekfolio-site/app.js");
await settle(); await settle();

test("the page shows the server's total and pages of ten, without downloading the list", () => {
  assert.equal(bodies().at(-1).pageSize, 10);
  assert.match($("main").textContent, /25 postings/);
  assert.match($("main").textContent, /Designer 10/);
  assert.match($("main").textContent, /1–10 of 25/);
  assert.equal(calls.some((c) => c.path === "/api/jobs"), false);
});

test("the next page is asked for and shown", async () => {
  await click($('[data-a="livepage"][data-v="2"]'));
  await settle();
  assert.equal(bodies().at(-1).page, 2);
  assert.match($("main").textContent, /Designer 20/);
});
