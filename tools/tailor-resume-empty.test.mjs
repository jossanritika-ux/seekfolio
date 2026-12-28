// Tailoring an uploaded resume that already needs no change: the Tailor page says what it checked and offers every skill the
// resume lacks for the user to confirm, and its counts match the lists. Run with: node --test tools/tailor-resume-empty.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle } from "./account-harness.mjs";

const LINES = ["Alex Example", "PRODUCT DESIGNER", "alex@example.com | 555-0100", "PROFESSIONAL SUMMARY", "Product designer who works in Figma and builds prototypes.", "SKILLS", "Figma, Prototyping, Sketch"];
const JOB = { id: "e1", title: "Product Designer", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/e1", salary: null, signals: { yearsRequired: null, skills: ["Figma", "Prototyping", "SQL"], sponsorship: null } };

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Alex Example" }, resume: { lines: LINES, fileName: "alex.docx", updatedAt: "2026-12-27T10:00:00Z" }, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/e1": json(200, { id: "e1", text: "Figma and prototyping, plus SQL and growth strategy for our product." }),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/e1"; await settle(); await tick(100);
location.hash = "#/tailor"; await settle();

const text = () => $("main").textContent.replace(/\s+/g, " ");

test("with nothing to change, the page says what was checked and what is left to confirm", () => {
  assert.match(text(), /0 suggested changes · 2 skills to confirm\. The posting names 4 skills SeekFolio checks for; your resume shows 2\./);
  assert.match(text(), /Your resume already shows 2 of 4 skills this posting names, and they are already in the best order\. 2 are not in your resume: confirm them below if you have them\. SeekFolio won’t add experience you don’t have\./);
  assert.doesNotMatch(text(), /nothing in your resume to reword/);
  assert.equal($$("article.chg").length, 0);
});

test("the confirm list is exactly the missing skills, and the counts agree with it", () => {
  assert.deepEqual($$('[data-a="skillhave"]').map((b) => b.dataset.v), ["SQL", "Growth"]);
  assert.deepEqual($$('[data-a="skillno"]').map((b) => b.dataset.v), ["SQL", "Growth"]);
});

test("confirming a skill the resume lacks adds it to the skills line only", async () => {
  await click($('[data-a="skillhave"][data-v="SQL"]'));
  assert.match(text(), /1 suggested change · 1 skill to confirm/);
  const out = $$(".resume-paper .ln").map((e) => e.textContent);
  assert.deepEqual(out.slice(0, 6), LINES.slice(0, 6), "no experience line is touched");
  await click($('[data-a="accept"]:not(.primary)'));
  assert.equal($$(".resume-paper .ln").map((e) => e.textContent)[6], "Figma, Prototyping, Sketch, SQL");
});
