// Tests for the slim job list (Task 24): the list carries `signals`, not the posting text, and the job page fetches the text.
// Run with: node --test tools/job-text.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
//
// Part 1: fitFor and skillsOf give the same answers from `signals` as they did from the text, checked against the table
// the Java side replays too (seekfolio-api/src/test/resources/job-signals-parity.json, made by the original JS patterns).
// Part 2: the real app.js in jsdom, with a fake /api/jobs and /api/jobs/{id}.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { JSDOM } from "jsdom";

const dom = new JSDOM(`<!doctype html><html><body><div id="app"></div></body></html>`, { url: "http://localhost:8080/", pretendToBeVisual: true });
const { window } = dom;
for (const k of ["window", "document", "localStorage", "location", "navigator", "DOMParser", "HTMLElement"]) {
  Object.defineProperty(globalThis, k, { value: window[k], configurable: true, writable: true });
}
globalThis.matchMedia = window.matchMedia = () => ({ matches: true, addEventListener() {}, addListener() {} });
globalThis.requestAnimationFrame = () => 0;
window.scrollTo = () => {};
window.HTMLElement.prototype.scrollIntoView = () => {};

const TEXTS = { a1: "We want 5+ years of design experience with Figma. We will not sponsor visas.\nSecond <b>line</b>.", b2: "Prototyping and SQL." };
const JOBS = ["a1", "b2", "c3"].map((id) => ({
  id, title: "Product Designer", company: "Figma", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: `https://example.com/${id}`, salary: null,
  signals: id === "a1" ? { yearsRequired: 5, skills: ["Figma"], sponsorship: "no" } : { yearsRequired: null, skills: [], sponsorship: null },
}));
const calls = [];
let failIds = new Set();
const gate = {}; // id -> promise the fake server waits for before answering
globalThis.fetch = async (url) => {
  calls.push(String(url));
  if (url === "/api/jobs") return { ok: true, status: 200, json: async () => ({ jobs: JOBS, failedSources: [], fetchedAt: null }) };
  const id = decodeURIComponent(String(url).replace("/api/jobs/", ""));
  if (gate[id]) await gate[id];
  if (failIds.has(id) || !(id in TEXTS)) return { ok: false, status: 404, json: async () => ({ error: "not_found" }) };
  return { ok: true, status: 200, json: async () => ({ id, text: TEXTS[id] }) };
};
window.fetch = globalThis.fetch;

const { fitFor, skillsOf, signalsOf, textSignals } = await import("../seekfolio-site/live.js");

const PARITY = JSON.parse(readFileSync(new URL("../seekfolio-api/src/test/resources/job-signals-parity.json", import.meta.url), "utf8"));
const S = { level: "Senior", exp: "6", loc: "Remote only", salary: "$100k", skills: { Figma: true, "Design systems": true, SQL: true } };
const job = (extra) => ({ title: "Senior Product Designer", location: "Remote", workplace: "Remote", salary: null, ...extra });

test("textSignals reproduces the original patterns on every row of the parity table", () => {
  assert.ok(PARITY.length >= 25);
  for (const { text, ...expected } of PARITY) assert.deepEqual(textSignals(text), expected, text);
});

test("fitFor gives the same rules from signals as from the text, for every row of the table and either visa setting", () => {
  for (const { text, ...signals } of PARITY) {
    for (const visa of [false, true]) {
      assert.deepEqual(fitFor(job({ signals }), S, visa), fitFor(job({ text }), S, visa), text);
    }
  }
});

test("fitFor messages: years, missing skills and sponsorship read as before", () => {
  const f = fitFor(job({ signals: { yearsRequired: 8, skills: ["Figma"], sponsorship: "no" } }), S, true);
  const by = Object.fromEntries(f.rules.map((r) => [r.name, r]));
  assert.deepEqual([by.Experience.state, by.Experience.detail], ["miss", "Asks for 8+ years"]);
  assert.deepEqual([by["Must-have skills"].state, by["Must-have skills"].detail], ["miss", "Design systems, SQL not mentioned"]);
  assert.deepEqual([by["Work authorization"].state, by["Work authorization"].detail], ["miss", "Posting says no sponsorship"]);
  const none = Object.fromEntries(fitFor(job({ signals: { yearsRequired: null, skills: ["Figma", "Design systems", "SQL"], sponsorship: "yes" } }), S, true).rules.map((r) => [r.name, r]));
  assert.deepEqual([none.Experience.state, none.Experience.detail], ["unknown", "Years not stated"]);
  assert.deepEqual([none["Must-have skills"].state, none["Must-have skills"].detail], ["fit", "Mentions Figma, Design systems, SQL"]);
  assert.deepEqual([none["Work authorization"].state, none["Work authorization"].detail], ["fit", "Posting offers sponsorship"]);
});

test("a job with neither signals nor text says nothing; signals win over text", () => {
  assert.deepEqual(signalsOf({}), { yearsRequired: null, skills: [], sponsorship: null });
  assert.deepEqual(skillsOf({ text: "Figma and SQL" }), ["Figma", "SQL"]);
  assert.deepEqual(skillsOf({ text: "Figma", signals: { yearsRequired: null, skills: ["SQL"], sponsorship: null } }), ["SQL"]);
});

// ---- Part 2: the real app ----
await import("../seekfolio-site/app.js");
const $ = (s) => document.querySelector(s);
const tick = () => new Promise((r) => setTimeout(r, 20));
const textCalls = () => calls.filter((c) => c !== "/api/jobs" && !c.startsWith("/api/me")); // the page also looks up the account on load

test("job page: shows a loading line, then the text in the same container, escaped; one fetch per id, cached", async () => {
  location.hash = "#/jobs"; await tick(); await tick();
  location.hash = "#/live/a1";
  await tick(); // the first render only
  assert.deepEqual(textCalls(), ["/api/jobs/a1"]);
  await tick();
  const box = $(".live-text");
  assert.ok(box, "the text container is there");
  assert.equal(box.textContent, TEXTS.a1);
  assert.equal(box.querySelector("b"), null, "posting text is escaped, never HTML");
  assert.equal($("p[role=status]"), null);

  location.hash = "#/jobs"; await tick();
  location.hash = "#/live/a1"; await tick();
  assert.equal($(".live-text").textContent, TEXTS.a1);
  assert.deepEqual(textCalls(), ["/api/jobs/a1"], "no second fetch for the same id");
});

test("job page: the fit panel reads signals, with no text anywhere in the list", async () => {
  location.hash = "#/live/a1"; await tick();
  assert.match(document.body.textContent, /Asks for 5\+ years/);
  assert.match(document.body.textContent, /Posting says no sponsorship|Skills the posting names/);
  assert.equal(JOBS.some((j) => "text" in j), false);
});

test("job page: a failed fetch says so and links to the original posting; another id is fetched on its own", async () => {
  failIds = new Set(["b2"]);
  location.hash = "#/live/b2"; await tick(); await tick();
  assert.equal($(".live-text"), null);
  assert.match($(".panel.posting").textContent, /Could not load the posting\./);
  const link = [...document.querySelectorAll(".panel.posting a.link")].find((a) => a.href === "https://example.com/b2");
  assert.ok(link, "a link to the original posting");
  assert.equal(link.rel, "noopener noreferrer");
  assert.deepEqual(textCalls(), ["/api/jobs/a1", "/api/jobs/b2"]);
});

test("job page: while the text is loading the line is the muted status line, then the failure message", async () => {
  let release;
  gate.c3 = new Promise((r) => { release = r; });
  location.hash = "#/live/c3"; await tick();
  const line = $("p[role=status]");
  assert.equal(line.textContent, "Loading the posting…");
  assert.match(line.className, /t-body-14 muted/);
  assert.equal($(".live-text"), null);
  release(); await tick();
  assert.equal($("p[role=status]"), null);
  assert.match($(".panel.posting").textContent, /Could not load the posting\./);
});

test("the resume target keeps the fetched text and the signals", async () => {
  const state = JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));
  const target = state.target;
  assert.ok(target, "a live posting was opened with the resume bar");
  assert.equal(target.id, "c3");
  assert.deepEqual(target.signals, { yearsRequired: null, skills: [], sponsorship: null });
});
