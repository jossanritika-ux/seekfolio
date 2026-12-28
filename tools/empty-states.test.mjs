// Empty states for a real account (demand-crawl Task 8): the real app.js in jsdom, signed in as an account with
// confirmed rules and no data. It never shows the sample person, applications, messages, stats or resume versions,
// and shows the owner-approved wording instead. Run with: node --test tools/empty-states.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, settle } from "./account-harness.mjs";

// This browser still holds the old sample state from before the sign-in.
openApp({ legacy: { apps: [{ id: "lumen", mono: "LH", title: "Product Designer II", company: "Lumen Health", day: 7, status: "Waiting", resume: "Original", timeline: [], messages: [] }], week: { replies: 2, interviews: 1 } } });
server.handle = standardServer({
  "GET /api/me": json(200, { id: "u1", email: "zed@example.com", alertFrequency: "OFF", csrf: "tok" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

const SAMPLES = /Ritika|Jossan|Lumen Health|Fernway|Juniper|Marlow|Orbit Labs|Pinewood|Dana Cole|Sam Ortiz|Northstar|ritika|ritikajossan|Outline Systems|Brightline|Heard back from|2 replies from 4 jobs|4 of 6 applications|Thursday, Dec 4|vs last week|sample data/;
const text = () => $("body").textContent.replace(/\s+/g, " ");
const visit = async (h) => { location.hash = h; await settle(); };
const noSamples = (where) => assert.doesNotMatch(text(), SAMPLES, where);

test("Today: greeting has no name, avatar is the first letter of the email", async () => {
  await visit("#/today");
  assert.equal($("h1").textContent, "Good morning");
  assert.equal($(".avatar").textContent, "Z");
  assert.doesNotMatch($(".avatar").outerHTML, /Ritika/);
  noSamples("today");
});

test("Today: Needs you, This week and Working for you wording", () => {
  assert.match(text(), /Needs you · 0/);
  assert.match(text(), /Nothing needs you yet\. Applications you track will show up here\./);
  assert.match(text(), /Your week fills in as you track applications\./);
  assert.match(text(), /Nothing running yet\. When you save a job or turn on alerts, you will see it here\./);
});

test("Today: this week counts are all zero", () => {
  assert.deepEqual($$(".stat b").map((b) => b.textContent), ["0", "0", "0"]);
  assert.match($(".weekpill").textContent, /0 replies · 0 interviews/);
});

test("Applied: one empty message, no sample applications", async () => {
  await visit("#/applied");
  assert.match(text(), /0 applications · 0 need a follow-up\./);
  assert.match(text(), /No applications yet\. Open a job and mark it applied to track it here\./);
  assert.equal($$(".app-row").length, 0);
  noSamples("applied");
});

test("Profile: resume versions are empty, with no sample file, links or people", async () => {
  await visit("#/profile/resume");
  assert.match(text(), /No resume yet\. Add one in Settings\./);
  assert.match(text(), /Tailored versions · 0/);
  assert.match(text(), /My work links · 0 of 3/);
  noSamples("profile resume");
  await visit("#/profile/accounts");
  assert.doesNotMatch(text(), /Connect Gmail|Email lookups \(Hunter\)/, "no Gmail or Hunter controls that cannot work");
  assert.match(text(), /SeekFolio can’t send messages or look up emails yet\./);
  assert.match(text(), /LinkedIn searches/);
  assert.doesNotMatch(text(), /Connections\.csv|Add file|Choose Connections/);
  noSamples("profile accounts");
});

test("Jobs and settings show no sample data", async () => {
  await visit("#/jobs");
  noSamples("jobs");
  await visit("#/profile/settings");
  noSamples("settings");
});

test("no Demo controls for the account, and clearing this browser keeps the account empty", async () => {
  assert.equal($('[data-a="demo"]'), null);
  await visit("#/profile/settings");
  assert.doesNotMatch(text(), /Demo controls|demo data/i);
  await click($('[data-a="reset"]'));
  await visit("#/today");
  assert.equal($("h1").textContent, "Good morning");
  assert.deepEqual($$(".stat b").map((b) => b.textContent), ["0", "0", "0"]);
  noSamples("after reset");
});

test("the old sample state in this browser is not kept for the account", () => {
  const saved = JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));
  assert.deepEqual(saved.apps, []);
  assert.deepEqual(saved.week, { replies: 0, interviews: 0 });
});
