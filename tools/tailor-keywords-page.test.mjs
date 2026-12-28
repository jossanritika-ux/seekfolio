// The Tailor page of an uploaded resume with the posting's keywords (GET /api/jobs/{id}/keywords): the real app.js in jsdom,
// the synthetic resume and a synthetic keyword answer. Run with: node --test tools/tailor-keywords-page.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, calls } from "./account-harness.mjs";
import { RESUME, POSTING } from "../seekfolio-site/tests/fixtures/synthetic-resume.mjs";

const JOB = { id: "g1", title: "Product Designer, Growth", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/g1", salary: null, signals: { yearsRequired: null, skills: ["Figma", "SQL"], sponsorship: null } };
const KEYWORDS = [
  { phrase: "checkout flow", score: 1, section: "required" },
  { phrase: "onboarding survey", score: 0.9, section: "required" },
  { phrase: "component library", score: 0.8, section: "other" },
  { phrase: "sql", score: 0.7, section: "required" },
  { phrase: "pricing page", score: 0.6, section: "preferred" },
  { phrase: "figma", score: 0.5, section: "required" },
];

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Alex Example", skills: ["Figma"] }, resume: { lines: RESUME, fileName: "alex.pdf", updatedAt: "2026-12-27T10:00:00Z" }, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/g1": json(200, { id: "g1", text: POSTING }),
  "GET /api/jobs/g1/keywords": json(200, { keywords: KEYWORDS, openPostings: 8300 }),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/g1"; await settle(); await tick(100);

const text = () => $("main").textContent.replace(/\s+/g, " ");
const preview = () => $$(".resume-paper .ln").map((e) => e.textContent);
const block = () => $$("section.panel").find((s) => /Keywords from this posting/.test(s.textContent));
const group = (title) => {
  const h = [...block().querySelectorAll("h3")].find((e) => e.textContent.startsWith(title));
  return h ? [...h.nextElementSibling.querySelectorAll("li")].map((li) => li.textContent) : [];
};

test("the Tailor page fetches the keywords once, with a GET and no body, and sends no resume text", async () => {
  location.hash = "#/tailor"; await settle(); await tick(20); await settle();
  const kw = calls.filter((c) => c.path.endsWith("/keywords"));
  assert.equal(kw.length, 1);
  assert.equal(kw[0].path, "/api/jobs/g1/keywords");
  assert.equal(kw[0].method, "GET");
  assert.equal(kw[0].body, undefined);
  for (const c of calls) for (const line of RESUME.slice(3)) assert.ok(!String(c.body ?? "").includes(line), `${c.method} ${c.path} carries no resume line`);
  location.hash = "#/live/g1"; await settle();
  location.hash = "#/tailor"; await settle(); await tick(20);
  assert.equal(calls.filter((c) => c.path.endsWith("/keywords")).length, 1, "kept for the session");
});

test("the keyword block lists in and not in the resume as lists, and the count agrees", () => {
  assert.ok(block(), "the block is shown");
  assert.deepEqual(group("In your resume"), ["checkout flow", "component library", "figma"]);
  assert.deepEqual(group("Not in your resume"), ["onboarding survey", "sql", "pricing page"]);
  assert.match(block().textContent, /3 of 6 keywords from this posting are in your resume\./);
  assert.match(block().textContent, /In your resume \(3\)/);
  assert.match(block().textContent, /Not in your resume \(3\)/);
  assert.equal(block().querySelectorAll("ul > li").length, 6);
});

test("missing keywords join the confirm list once, after the skills, without repeating SQL", () => {
  const asked = $$('[data-a="skillhave"]').map((b) => b.dataset.v);
  assert.ok(asked.includes("SQL"));
  assert.ok(!asked.includes("sql"), "the skill question covers it");
  assert.deepEqual(asked.slice(-2), ["onboarding survey", "pricing page"]);
  const head = text().match(/(\d+) suggested changes? · (\d+) skills? to confirm/);
  assert.equal(+head[2], asked.length);
});

test("move-ups use the keyword scores", () => {
  const cards = $$("article.chg").filter((c) => /Line order/.test(c.textContent));
  assert.ok(cards.length >= 1);
  for (const card of cards) assert.match(card.textContent, /names keywords the posting asks for/);
  // The block's lines score 1.0 (checkout flow), 0.8 (component library), 0, 0.5 (figma), 0, 0: the first two are already in
  // order, so the Figma line moves above the planning line.
  const [before, after] = [...cards[0].querySelectorAll("p")].map((p) => p.textContent);
  assert.equal(before, RESUME[9]);
  assert.equal(after, RESUME[10]);
});

test("I have this adds the keyword to the skills line only", async () => {
  await click($('[data-a="skillhave"][data-v="onboarding survey"]'));
  for (let guard = 0; guard < 10 && $('[data-a="accept"]:not(.primary)'); guard++) await click($('[data-a="accept"]:not(.primary)'));
  const out = preview();
  assert.ok(out[16].endsWith(", onboarding survey"), out[16]);
  assert.equal(out.filter((l) => l.includes("onboarding survey")).length, 1, "nowhere else");
  assert.equal(out.length, RESUME.length);
});
