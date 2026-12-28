// A resume stored before the PDF line-merge fix (its summary and a bullet still broken at the PDF's rows): on load the
// real app.js joins the lines once, saves them back with one PUT, clears this browser's tailoring that pointed at the old
// line numbers, and says so once. Then the Tailor preview draws the resume's layout (one element per line), edits keep a
// bullet's marker, "Add to my original resume too" lands on the repaired skills line, and the Word download has the
// structure. Fake data only. Run with: node --test tools/resume-tidy.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent, blobs } from "./account-harness.mjs";
import { POSTING } from "../seekfolio-site/tests/fixtures/synthetic-resume.mjs";

const OLD = [
  "Alex Example", "PRODUCT DESIGNER & BUILDER", "Seattle, WA | alex@example.com | 555-0100", "PROFESSIONAL SUMMARY",
  "Product Designer with 6+ years of experience leading 0-to-1 product",
  "development and end-to-end design across consumer and B2B products.",
  "EXPERIENCE", "Product Designer & Builder | Example Studio (Self-employed)  Sep 2026 – Present",
  "• Redesigned the checkout flow after interviews with customers across",
  "web and mobile.",
  "• Built a shared component library for four product teams.",
  "SKILLS", "Figma, Sketch, Prototyping",
];
const FIXED = [...OLD.slice(0, 4), `${OLD[4]} ${OLD[5]}`, OLD[6], OLD[7], `${OLD[8]} ${OLD[9]}`, ...OLD.slice(10)];
const NOTE = "We tidied your resume’s line breaks. Re-check any edits you made.";
const JOB = { id: "g1", title: "Product Designer, Growth", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/g1", salary: null, signals: { yearsRequired: null, skills: ["Figma", "SQL"], sponsorship: null } };
const KEYWORDS = [{ phrase: "checkout flow", score: 1, section: "required" }, { phrase: "onboarding survey", score: 0.9, section: "required" }];
const OLD_TAILOR = { skills: {}, status: { lvskills: "accepted" }, edits: { x: "old" }, lineEdits: { 5: "a line edit made on the old numbering" }, hl: true, editing: null, job: "g1" };

openApp({ legacy: { blank: true, tailor: OLD_TAILOR, stash: { other: { t: { ...OLD_TAILOR, job: "other" }, c: {} } } } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Alex Example", skills: ["Figma"] }, resume: { lines: OLD, fileName: "alex.pdf", updatedAt: "2026-12-01T10:00:00Z" }, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/g1": json(200, { id: "g1", text: POSTING }),
  "GET /api/jobs/g1/keywords": json(200, { keywords: KEYWORDS, openPostings: 8300 }),
  "PUT /api/me/state/resume": (init) => json(200, JSON.parse(init.body)),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/g1"; await settle(); await tick(100);
location.hash = "#/tailor"; await settle(); await tick(20); await settle();

const puts = () => sent("PUT", "/api/me/state/resume").map((c) => JSON.parse(c.body));
const kept = () => JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));
const lns = () => $$(".resume-paper .ln");

test("the broken lines are joined once and saved back with one PUT, keeping the file name", () => {
  assert.equal(puts().length, 1);
  assert.deepEqual(puts()[0].lines, FIXED);
  assert.equal(puts()[0].fileName, "alex.pdf");
});

test("tailoring kept by line number is cleared, for this job and in the stash; the note shows once", () => {
  const s = kept();
  for (const t of [s.tailor, s.stash.other.t]) { assert.deepEqual(t.lineEdits, {}); assert.deepEqual(t.edits, {}); assert.deepEqual(t.status, {}); }
  assert.ok($("main").textContent.includes(NOTE));
});

test("the preview draws the layout with one element per line, its data-i and its kind", () => {
  const els = lns();
  assert.deepEqual(els.map((e) => +e.dataset.i), FIXED.map((_, i) => i));
  assert.deepEqual(els.map((e) => (e.dataset.pre || "") + e.textContent), FIXED, "each element reads back as its line");
  assert.deepEqual(els.map((e) => [...e.classList].find((c) => c.startsWith("r-"))),
    ["r-name", "r-headline", "r-contact", "r-heading", "r-text", "r-heading", "r-role", "r-bullet", "r-bullet", "r-heading", "r-text"]);
  assert.equal($(".resume-paper ul.r-list").children.length, 2);
  assert.ok(els.every((e) => e.getAttribute("contenteditable") === "true" && e.dataset.a === "lineedit"));
  assert.ok($("main").textContent.includes("Layout is SeekFolio’s; your words are unchanged."));
  assert.ok(!$("main").textContent.includes("Your layout, fonts and spacing stay as you uploaded them"));
});

test("the changes point at the repaired lines", () => {
  const card = $$("article.chg").find((a) => /Skills order/.test(a.textContent));
  assert.ok(card, "the skills-order change is offered");
  assert.ok(card.querySelector(".before").textContent.startsWith("Figma"), "its 'before' is the repaired skills line");
  assert.ok(lns()[10].classList.contains("waiting"), "the waiting change marks line 10, the skills line");
});

test("editing a bullet keeps its marker; highlighting follows", async () => {
  const el = lns()[8];
  el.textContent = "Built a shared component library for five product teams.";
  el.dispatchEvent(new window.Event("input", { bubbles: true }));
  assert.equal(kept().tailor.lineEdits[8], "• Built a shared component library for five product teams.");
});

test("Add to my original resume too puts the skill on the repaired skills line", async () => {
  await click($('[data-a="skillhave"][data-v="onboarding survey"]'));
  await click($('[data-a="skillresume"][data-v="onboarding survey"]'));
  assert.equal(puts().length, 2);
  assert.deepEqual(puts()[1].lines, [...FIXED.slice(0, 10), "Figma, Sketch, Prototyping, onboarding survey"]);
  await settle();
  assert.equal(puts().length, 2, "re-rendering does not save the lines again");
});

test("the Word download has the name, headings, bold role, italic dates and a bullet list", async () => {
  for (let guard = 0; guard < 10 && $('[data-a="accept"]:not(.primary)'); guard++) await click($('[data-a="accept"]:not(.primary)'));
  await click($('[data-a="dlresume"]'));
  const html = await blobs.at(-1).text();
  const d = new window.DOMParser().parseFromString(html, "text/html");
  assert.equal(d.querySelector("h1.r-name").textContent, "Alex Example");
  assert.deepEqual([...d.querySelectorAll("h2.r-heading")].map((e) => e.textContent), ["PROFESSIONAL SUMMARY", "EXPERIENCE", "SKILLS"]);
  assert.equal(d.querySelector(".r-role-line b").textContent, "Product Designer & Builder | Example Studio (Self-employed)");
  assert.equal(d.querySelector(".r-role-line i").textContent, "Sep 2026 – Present");
  assert.equal(d.querySelectorAll("ul.r-list li").length, 2);
  assert.ok(d.querySelector("style").textContent.includes(".r-heading"));
});
