// The sample (demo) resume: tailoring a live posting and the LinkedIn searches stay as they were, apart from the Connections.csv
// import being gone. The dev sign-in user is not a "real" account, so it sees the demo. Run with: node --test tools/tailor-demo.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, calls } from "./account-harness.mjs";

const JOB = { id: "d1", title: "Product Designer", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/d1", salary: null, signals: { yearsRequired: null, skills: ["Prototyping", "Usability testing", "SQL"], sponsorship: null } };

openApp({ legacy: { conn: { file: "Connections.csv", list: [] } } });
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: null, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/d1": json(200, { id: "d1", text: "Growth strategy, enterprise software, SQL and prototyping." }),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/d1"; await settle(); await tick(100);

const text = () => $("main").textContent.replace(/\s+/g, " ");

test("the sample resume gets its canned rewordings and the same header, whatever the posting text says", async () => {
  location.hash = "#/tailor"; await settle();
  assert.match(text(), /3 suggested changes · 1 skill to confirm\. The posting names 3 skills SeekFolio checks for; your resume shows 2\./);
  assert.deepEqual($$("article.chg .eyebrow:first-child").map((e) => e.textContent), ["Change 01 · Prototyping", "Change 02 · Usability testing", "Change 03 · Skills order"]);
  assert.deepEqual($$('[data-a="skillhave"]').map((b) => b.dataset.v), ["SQL"]);
  assert.doesNotMatch(text(), /Line order/);
  // The posting keywords are for an uploaded resume only: the sample never asks for them.
  assert.equal(calls.filter((c) => c.path.endsWith("/keywords")).length, 0);
  assert.doesNotMatch(text(), /Keywords from this posting/);
});

test("the demo has no Add to my original resume too after I have this", async () => {
  await click($('[data-a="skillhave"][data-v="SQL"]'));
  assert.match(text(), /✓ You have this/);
  assert.equal($('[data-a="skillresume"]'), null);
  assert.doesNotMatch(text(), /Add to my original resume too/);
  await click($('[data-a="undoskill"][data-v="SQL"]'));
});

test("the demo's People page keeps its sample school and employer searches, and has no file import", async () => {
  location.hash = "#/live/d1"; await settle();
  await click($('[data-a="people"]'));
  const sheet = $(".sheet");
  assert.doesNotMatch(sheet.textContent, /Connections\.csv|Choose Connections|Use sample data/);
  assert.equal(sheet.querySelectorAll('input[type="file"], [data-drop="csv"]').length, 0);
  const labels = [...sheet.querySelectorAll("a[href*='linkedin.com/search']")].map((a) => a.closest(".row").querySelector("span").textContent);
  assert.deepEqual(labels.slice(-4), ["People at Acme Labs", "Your 2nd connections at Acme Labs", "University of Washington alumni at Acme Labs", "Outline Systems alumni at Acme Labs"]);
});

test("a Connections.csv kept by an earlier visit is dropped", () => {
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).conn, undefined);
});
