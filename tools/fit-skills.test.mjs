// Must-have skills from the account's own resume, "+ Add skill", "Also add to my resume", Widen filters on an empty Jobs list
// (server search) and the "How job fit rules work" steps, in the real app.js under jsdom for a signed-in account whose
// profile and resume are on the server. Run with: node --test tools/fit-skills.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent, calls, JOBS } from "./account-harness.mjs";

const RESUME = { lines: ["Ann Lee", "Product Designer at Acme", "Led user research and usability testing for B2B SaaS", "Skills: Figma, Prototyping, SQL"], fileName: "ann.pdf" };
const STATE = { profile: { name: "Ann Lee", skills: ["Figma", "Research"] }, resume: RESUME, fitRules: { version: 1, confirmed: true, level: "Senior", titles: { "Product Designer": true, "UX Designer": false }, country: "DE" }, saved: [], applications: [] };
// The resume answer the server gives next (a 403 for the consent test); the search returns no postings for the user's
// filters, and some for each widened one.
let resumeAnswer = (init) => json(200, JSON.parse(init.body));
const searchTotal = (b) => (b.titles.length && b.country ? 0 : !b.titles.length && b.country ? 4 : b.titles.length ? 7 : 11);
openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": () => json(200, STATE),
  "PUT /api/me/state/resume": (init) => resumeAnswer(init),
  "POST /api/jobs/search": (init) => { const b = JSON.parse(init.body); const total = searchTotal(b); return json(200, { jobs: total ? JOBS : [], total, page: 1, fetchedAt: null, failedSources: [] }); },
});
await import("../seekfolio-site/app.js");
await settle();

const main = () => $("main").textContent;
const boxes = () => $$('main [data-a="skill"]');
const names = () => boxes().map((b) => b.textContent.trim());
const ticked = () => boxes().filter((b) => b.getAttribute("aria-checked") === "true").map((b) => b.textContent.trim());
const box = (name) => boxes().find((b) => b.textContent.trim() === name);
const esc = () => { document.activeElement.dispatchEvent(new window.KeyboardEvent("keydown", { key: "Escape", bubbles: true })); return settle(); };
const type = async (text) => { const i = $("#fit-newskill"); i.value = text; i.dispatchEvent(new window.Event("input", { bubbles: true })); };
const resumePuts = () => sent("PUT", "/api/me/state/resume").map((c) => JSON.parse(c.body).lines);

test("tutorial: the first visit to Fit rules opens the steps, with focus on the step", async () => {
  location.hash = "#/profile/fit"; await settle();
  const dialog = $('[role="dialog"][data-tour]');
  assert.ok(dialog, "the steps show");
  assert.match(dialog.textContent, /How job fit rules work · Step 1 of 5/);
  assert.match(dialog.textContent, /Job titles decide which postings you see/);
  assert.equal(document.activeElement, $("#tour-h"), "focus is on the step heading");
  assert.equal($('[data-a="tourback"]').disabled, true);
  assert.equal($('[data-a="touropen"]'), null, "no reopen link while it is open");
});

test("tutorial: Next and Back move through the five steps, Done closes it and the link reopens it", async () => {
  const seen = [];
  for (let i = 0; i < 4; i++) { seen.push($("#tour-h").textContent); await click($('[data-a="tournext"]')); }
  seen.push($("#tour-h").textContent);
  assert.deepEqual(seen, ["Job titles decide what you see", "Each rule marks a posting", "Must-have skills", "Deal-breakers", "Nothing showing?"]);
  assert.match($('[data-tour]').textContent, /✓ fits, ✗ doesn’t, or \? not stated|Widen filters/);
  await click($('[data-a="tourback"]'));
  assert.equal($("#tour-h").textContent, "Deal-breakers");
  assert.equal($("#tour-p").textContent, "Deal-breakers, under More rules, are not applied to live postings yet.");
  await click($('[data-a="tournext"]'));
  await click($('[data-tour] [data-a="tourclose"].primary'));
  assert.equal($("[data-tour]"), null);
  assert.equal(document.activeElement, $('[data-a="touropen"]'), "focus goes back to the link");
  await click($('[data-a="touropen"]'));
  assert.ok($("[data-tour]"), "the link reopens it");
  assert.match($("#tour-h").textContent, /Job titles/);
});

test("tutorial: Escape closes it, and a later visit does not open it again", async () => {
  await esc();
  assert.equal($("[data-tour]"), null, "Escape closed it");
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).fitTourSeen, true);
  location.hash = "#/today"; await settle();
  location.hash = "#/profile/fit"; await settle();
  assert.equal($("[data-tour]"), null, "shown once");
  assert.ok($('[data-a="touropen"]'));
});

test("the list is the resume's and profile's skills, none ticked, with the count line", () => {
  assert.deepEqual(names(), ["Figma", "Research", "Prototyping", "Usability testing", "User research", "SQL", "B2B SaaS"]);
  assert.deepEqual(ticked(), [], "nothing is ticked by default");
  assert.match(main(), /You have 7 skills in your resume\. Select up to 5 that a job must mention\./);
  assert.match(main(), /0 selected/);
  assert.doesNotMatch(main(), /Upload your resume to list your own skills/);
  assert.equal(box("Design systems"), undefined, "the sample list is not shown");
});

test("at most 5: the other boxes are disabled with a note, and unticking one frees them", async () => {
  for (const n of ["Figma", "Research", "Prototyping", "Usability testing", "User research"]) await click(box(n));
  assert.match(main(), /5 selected/);
  assert.match(main(), /Untick one to choose another\./);
  assert.equal(box("SQL").disabled, true); assert.equal(box("B2B SaaS").disabled, true);
  assert.equal(box("Figma").disabled, false, "ticked ones can still be unticked");
  box("SQL").removeAttribute("disabled"); await click(box("SQL"));
  assert.deepEqual(ticked().length, 5, "a sixth cannot be ticked");
  await click(box("Research"));
  assert.match(main(), /4 selected/);
  assert.doesNotMatch(main(), /Untick one to choose another/);
  assert.equal(box("SQL").disabled, false);
});

test("+ Add skill: trims, refuses blanks and duplicates, adds it ticked while under 5, and keeps it in the profile", async () => {
  await click($('[data-a="addskill"]'));
  assert.equal(document.activeElement, $("#fit-newskill"));
  assert.equal($("#fit-newskill").getAttribute("maxlength"), "60");
  const also = $('[data-a="fitskillresume"]');
  assert.equal(also.textContent.trim(), "Also add to my resume"); assert.equal(also.getAttribute("aria-checked"), "false");
  await type("   "); await click($('[data-a="fitskilladd"]'));
  assert.match(main(), /Type a skill first\./);
  await type("  sql "); await click($('[data-a="fitskilladd"]'));
  assert.match(main(), /sql is already in the list\./);
  await type("  Kotlin  "); await click($('[data-a="fitskilladd"]'));
  assert.equal($("#fit-newskill"), null, "the field closes");
  assert.ok(names().includes("Kotlin"));
  assert.deepEqual(ticked().includes("Kotlin"), true, "ticked: only 4 were");
  assert.ok($('[aria-label="Remove Kotlin"]'), "an added skill has a remove button");
  assert.equal($('[aria-label="Remove Figma"]'), null, "resume skills do not");
  await tick(1200);
  const profile = sent("PUT", "/api/me/state/profile").map((c) => JSON.parse(c.body)).pop();
  assert.deepEqual(profile.skills, ["Figma", "Research", "Kotlin"]);
  assert.equal(resumePuts().length, 0, "the resume is not touched without the box");
  await settle(); await tick(1200);
  const rules = sent("PUT", "/api/me/state/fit-rules").map((c) => JSON.parse(c.body)).pop();
  assert.equal(rules.skills.Kotlin, true);
});

test("an added skill when 5 are ticked is added unticked; Remove takes it out of the list and profile, not the resume", async () => {
  assert.match(main(), /5 selected/);
  await click($('[data-a="addskill"]')); await type("Service design"); await click($('[data-a="fitskilladd"]'));
  assert.equal(box("Service design").getAttribute("aria-checked"), "false");
  assert.equal(box("Service design").disabled, true);
  await click($('[aria-label="Remove Service design"]'));
  assert.equal(box("Service design"), undefined);
  await tick(1200);
  assert.deepEqual(sent("PUT", "/api/me/state/profile").map((c) => JSON.parse(c.body)).pop().skills, ["Figma", "Research", "Kotlin"]);
  assert.equal(resumePuts().length, 0, "removing never edits the resume");
  await click(box("Kotlin"));
  assert.match(main(), /4 selected/);
});

test("Also add to my resume: a 403 consent_required shows the consent prompt and leaves the lines as they were", async () => {
  resumeAnswer = () => json(403, { error: "consent_required" });
  await click($('[data-a="addskill"]')); await type("Figjam"); await click($('[data-a="fitskillresume"]'));
  assert.equal($('[data-a="fitskillresume"]').getAttribute("aria-checked"), "true");
  await click($('[data-a="fitskilladd"]'));
  assert.deepEqual(resumePuts().pop(), [...RESUME.lines.slice(0, 3), "Skills: Figma, Prototyping, SQL, Figjam"]);
  assert.match(main(), /To add “Figjam” to your resume, SeekFolio needs to store your resume\./);
  assert.match(main(), /Store the text of my resume on my account/);
  assert.equal($('[data-a="fitskillconsent"]').disabled, true, "the box must be ticked first");
  assert.ok(box("Figjam"), "the skill itself is still added to the list");
});

test("Also add to my resume: after the consent tick the skill goes on the skills line once (the 403 changed nothing), with its label and separator", async () => {
  resumeAnswer = (init) => json(200, JSON.parse(init.body));
  await click($('[data-a="resumetick"]'));
  await click($('[data-a="fitskillconsent"]'));
  assert.equal(sent("PUT", "/api/me/state/consent/resume_storage").length, 1);
  assert.deepEqual(resumePuts().pop(), [...RESUME.lines.slice(0, 3), "Skills: Figma, Prototyping, SQL, Figjam"]);
  assert.match($(".toast").textContent, /Added Figjam to your resume\./);
  await click($('[data-a="addskill"]')); await type("Miro"); await click($('[data-a="fitskillresume"]')); await click($('[data-a="fitskilladd"]'));
  assert.deepEqual(resumePuts().pop(), [...RESUME.lines.slice(0, 3), "Skills: Figma, Prototyping, SQL, Figjam, Miro"], "the kept lines are the page's lines now");
  for (const n of ["Figjam", "Miro"]) if (box(n).getAttribute("aria-checked") === "true") await click(box(n));
});

test("widen filters: an empty Jobs list shows one button per filter that empties it, with counts from one search each", async () => {
  location.hash = "#/jobs"; await settle(); await tick(500); await settle();
  assert.match(main(), /No jobs match all your rules/);
  const labels = $$('main [data-a="widen"]').map((b) => b.textContent.trim());
  assert.deepEqual(labels, ["Show all job titles · 4 postings", "Any location · 7 postings"]);
  const counts = calls.filter((c) => c.path === "/api/jobs/search").map((c) => JSON.parse(c.body)).filter((b) => b.pageSize === 1);
  assert.equal(counts.length, 2, "one count search per button");
  await tick(600); await settle();
  assert.equal(calls.filter((c) => c.path === "/api/jobs/search" && JSON.parse(c.body).pageSize === 1).length, 2, "not asked again");
});

test("widen filters: a button changes that setting, saves it, and Undo puts it back", async () => {
  await click($('main [data-a="widen"][data-v="place"]'));
  assert.match($(".toast").textContent, /Showing every location\./);
  assert.doesNotMatch(main(), /No jobs match all your rules/, "the list is no longer empty");
  await tick(1200);
  assert.equal(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).country, "", "saved as usual");
  assert.equal(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).titles["Product Designer"], true, "titles untouched");
  await click($('.toast [data-a="undo"]'));
  await settle(); await tick(1200);
  assert.equal(JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body).country, "DE");
  assert.match(main(), /No jobs match all your rules/);
  await click($('main [data-a="widen"][data-v="titles"]'));
  assert.match($(".toast").textContent, /Showing all job titles\./);
  await tick(1200);
  const body = JSON.parse(sent("PUT", "/api/me/state/fit-rules").pop().body);
  assert.deepEqual([body.titles["Product Designer"], body.country], [false, "DE"]);
});

test("the Jobs search sends the ticked must-have skills, custom ones included", async () => {
  location.hash = "#/profile/fit"; await settle();
  await click(box("Kotlin"));
  location.hash = "#/jobs"; await settle();
  const last = calls.filter((c) => c.path === "/api/jobs/search").map((c) => JSON.parse(c.body)).filter((b) => b.pageSize !== 1).pop();
  assert.deepEqual(last.rules.skills.sort(), ["Figma", "Kotlin", "Prototyping", "Usability testing", "User research"]);
});
