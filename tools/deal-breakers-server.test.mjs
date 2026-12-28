// A signed-in account's deal-breakers come back from the server with its fit rules, travel in every /api/jobs/search
// body, are saved when they change, and Widen filters offers "Turn off deal-breakers" counted with one search, with
// Undo. Run with: node --test tools/deal-breakers-server.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent, calls, JOBS } from "./account-harness.mjs";

const STATE = { profile: { name: "Ann Lee" }, resume: null, saved: [], applications: [],
  fitRules: { version: 1, confirmed: true, level: "Senior", titles: { "Product Designer": true }, moreRules: { onsite: false, nosalary: true, agency: true } } };
// The fake search: nothing while a deal-breaker is on, three postings without them.
const on = (b) => b.rules.hideOnsite || b.rules.hideNoSalary || b.rules.hideAgencies;
openApp({ legacy: { blank: true, fitTourSeen: true } });
server.handle = standardServer({
  "GET /api/me/state": () => json(200, STATE),
  "POST /api/jobs/search": (init) => { const b = JSON.parse(init.body), total = on(b) ? 0 : 3; return json(200, { jobs: total ? JOBS : [], total, page: 1, fetchedAt: null, failedSources: [] }); },
});
await import("../seekfolio-site/app.js");
await settle();

const searches = () => calls.filter((c) => c.path === "/api/jobs/search").map((c) => JSON.parse(c.body));
const main = () => $("main").textContent;

test("the saved deal-breakers reach the search as booleans", async () => {
  location.hash = "#/jobs"; await settle(); await tick(500); await settle();
  const page = searches().filter((b) => b.pageSize !== 1).pop();
  assert.deepEqual([page.rules.hideOnsite, page.rules.hideNoSalary, page.rules.hideAgencies], [false, true, true]);
  assert.match(main(), /No jobs match all your rules/);
  assert.match(main(), /2 deal-breakers on: they hide postings entirely/);
});

test("Turn off deal-breakers shows its count from one search, and Undo puts them back and saves them", async () => {
  const deal = $('main [data-a="widen"][data-v="deal"]');
  assert.equal(deal.textContent.trim(), "Turn off deal-breakers · 3 postings");
  const counts = searches().filter((b) => b.pageSize === 1 && !on(b));
  assert.equal(counts.length, 1, "one count search for the button");
  await tick(600); await settle();
  assert.equal(searches().filter((b) => b.pageSize === 1 && !on(b)).length, 1, "not asked again");
  await click(deal); await tick(1200);
  assert.doesNotMatch(main(), /No jobs match all your rules/);
  assert.deepEqual(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).moreRules, { onsite: false, nosalary: false, agency: false });
  await click($('.toast [data-a="undo"]')); await settle(); await tick(1200);
  assert.deepEqual(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).moreRules, { onsite: false, nosalary: true, agency: true });
  assert.match(main(), /No jobs match all your rules/);
});

test("a box ticked on Fit rules is saved and sent with the next search", async () => {
  location.hash = "#/profile/fit"; await settle();
  if (!$('[data-a="moreRule"]')) await click($('[data-a="more"]'));
  await click($('[data-a="moreRule"][data-v="onsite"]')); await tick(1200);
  assert.equal(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).moreRules.onsite, true);
  location.hash = "#/jobs"; await settle(); await tick(50);
  assert.equal(searches().filter((b) => b.pageSize !== 1).pop().rules.hideOnsite, true);
});
