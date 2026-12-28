// "Add to my original resume too" on the Tailor page: after "I have this", a signed-in account with a stored resume can put the
// skill on the stored resume's skills line (addSkillToResume, the helper Fit rules uses). The real app.js in jsdom with the
// synthetic resume. tailor-original-resume-noline.test.mjs runs it again on a resume with no skills line ("Skills: <skill>").
// Run with: node --test tools/tailor-original-resume.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent } from "./account-harness.mjs";
import { RESUME as FULL, POSTING } from "../seekfolio-site/tests/fixtures/synthetic-resume.mjs";

const noLine = globalThis.SEEKFOLIO_NO_SKILLS_LINE === true;
const RESUME = noLine ? FULL.slice(0, 15) : FULL;
const JOB = { id: "g1", title: "Product Designer, Growth", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/g1", salary: null, signals: { yearsRequired: null, skills: ["Figma", "SQL"], sponsorship: null } };
const KEYWORDS = [{ phrase: "checkout flow", score: 1, section: "required" }, { phrase: "onboarding survey", score: 0.9, section: "required" }, { phrase: "pricing page", score: 0.6, section: "preferred" }];
let resumeAnswer = (init) => json(200, JSON.parse(init.body));

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Alex Example", skills: ["Figma"] }, resume: { lines: RESUME, fileName: "alex.pdf", updatedAt: "2026-12-27T10:00:00Z" }, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/g1": json(200, { id: "g1", text: POSTING }),
  "GET /api/jobs/g1/keywords": json(200, { keywords: KEYWORDS, openPostings: 8300 }),
  "PUT /api/me/state/resume": (init) => resumeAnswer(init),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/g1"; await settle(); await tick(100);
location.hash = "#/tailor"; await settle(); await tick(20); await settle();

const SKILL = "onboarding survey";
const asked = () => $$('[data-a="skillhave"]').map((b) => b.dataset.v);
const also = () => $$('[data-a="skillresume"]').map((b) => b.dataset.v);
const puts = () => sent("PUT", "/api/me/state/resume").map((c) => JSON.parse(c.body).lines);
const group = (title) => {
  const block = $$("section.panel").find((s) => /Keywords from this posting/.test(s.textContent));
  const h = [...block.querySelectorAll("h3")].find((e) => e.textContent.startsWith(title));
  return h ? [...h.nextElementSibling.querySelectorAll("li")].map((li) => li.textContent) : [];
};
const preview = () => $$(".resume-paper .ln").map((e) => e.textContent);
const want = noLine ? [...RESUME, `Skills: ${SKILL}`] : [...RESUME.slice(0, 16), `${RESUME[16]}, ${SKILL}`];

test("the button shows only after I have this, on that row", async () => {
  assert.ok(asked().includes(SKILL));
  assert.deepEqual(also(), [], "no button before an answer");
  await click($('[data-a="skillno"][data-v="pricing page"]'));
  assert.deepEqual(also(), [], "not after I don't");
  await click($(`[data-a="skillhave"][data-v="${SKILL}"]`));
  assert.deepEqual(also(), [SKILL]);
  assert.equal($('[data-a="skillresume"]').textContent.trim(), "Add to my original resume too");
});

test("a 403 consent_required shows the consent prompt and leaves the lines as they were", async () => {
  resumeAnswer = () => json(403, { error: "consent_required" });
  await click($(`[data-a="skillresume"][data-v="${SKILL}"]`));
  assert.deepEqual(puts(), [want]);
  assert.match($("main").textContent, new RegExp(`To add “${SKILL}” to your resume, SeekFolio needs to store your resume\\.`));
  assert.ok(group("Not in your resume").includes(SKILL), "still not in the resume");
  assert.deepEqual(also(), [SKILL], "the action is still there");
  assert.deepEqual(preview().length, RESUME.length, "no line was added");
  await click($('[data-a="fitskillnoconsent"]'));
});

test("the skill goes on the stored resume's skills line with one PUT, and into the profile", async () => {
  resumeAnswer = (init) => json(200, JSON.parse(init.body));
  await click($(`[data-a="skillresume"][data-v="${SKILL}"]`));
  assert.equal(puts().length, 2, "one PUT for this click");
  assert.deepEqual(puts()[1], want);
  await tick(1200);
  assert.ok(JSON.parse(sent("PUT", "/api/me/state/profile").pop().body).skills.includes(SKILL));
});

test("afterwards it is in your resume: out of the confirm list, under In your resume, the row says so, no duplicate", async () => {
  assert.ok(!asked().includes(SKILL));
  assert.ok(group("In your resume").includes(SKILL));
  assert.ok(!group("Not in your resume").includes(SKILL));
  assert.deepEqual(also(), [], "the action is gone");
  assert.match($("main").textContent, new RegExp(`${SKILL}\\s*✓ Added to your resume`));
  for (let guard = 0; guard < 10 && $('[data-a="accept"]:not(.primary)'); guard++) await click($('[data-a="accept"]:not(.primary)'));
  assert.equal(preview().filter((l) => l.includes(SKILL)).length, 1, "once, on the skills line");
});
