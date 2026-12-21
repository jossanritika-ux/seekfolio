// Required onboarding (demand-crawl Task 7): the real app.js in jsdom, signed in as a real account whose server
// fit rules are not confirmed. It is held in onboarding, cannot leave, is not offered "Save and finish later",
// sends nothing until it finishes, and then sends its rules with confirmed true. Run with: node --test tools/onboarding-gate.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, $$, click, tick, settle, sent } from "./account-harness.mjs";

openApp();
let confirmed = false;
server.handle = standardServer({
  "GET /api/me/state": () => json(200, { profile: null, fitRules: confirmed ? { version: 1, confirmed: true } : { version: 1, confirmed: false, level: "Senior" }, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

const puts = () => sent("PUT", "/api/me/state/fit-rules");

test("a signed-in account with unconfirmed rules is routed to the welcome screen", () => {
  assert.equal(location.hash, "#/welcome");
  assert.match($("body").textContent, /Find the right jobs\. Apply with your real experience\./);
});

test("it cannot leave onboarding by the address bar or by a link", async () => {
  for (const h of ["#/today", "#/jobs", "#/profile/fit", "#/applied"]) { location.hash = h; await settle(); assert.equal(location.hash, "#/welcome", h); }
  assert.equal($(".onb") !== null, true);
});

test("Save and finish later is not offered on any step", async () => {
  for (const h of ["#/welcome", "#/onb/resume", "#/onb/check", "#/onb/rules"]) {
    location.hash = h; await settle();
    assert.equal(location.hash, h);
    assert.equal(/Save and finish later/.test($("body").textContent), false, h);
    assert.equal($('[data-a="finishlater"]'), null, h);
  }
});

test("editing rules during onboarding sends nothing", async () => {
  location.hash = "#/onb/rules"; await settle();
  await click($$('[data-a="title"]')[2]);
  await tick(1300);
  assert.equal(puts().length, 0);
  assert.equal(calls.filter((c) => c.method === "PUT").length, 0);
});

test("finishing onboarding sends the rules once with confirmed true, and unlocks the app", async () => {
  location.hash = "#/onb/rules"; await settle();
  const before = $$('[data-a="title"]').filter((b) => b.classList.contains("selected")).map((b) => b.dataset.v);
  confirmed = true; // what the server will answer after the save
  await click($('[data-a="nav"][data-v="onb/finding"]'));
  assert.equal(location.hash, "#/onb/finding");
  assert.equal(puts().length, 0, "debounced");
  await tick(1200);
  assert.equal(puts().length, 1);
  const body = JSON.parse(puts()[0].body);
  assert.equal(body.confirmed, true);
  for (const t of before) assert.equal(body.titles[t], true, t);
  location.hash = "#/today"; await settle();
  assert.equal(location.hash, "#/today", "no longer sent back");
  await tick(1200);
  assert.equal(puts().length, 1);
});
