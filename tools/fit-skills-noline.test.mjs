// A signed-in account whose resume has no skills line: "Also add to my resume" adds a last line "Skills: <skill>". Once the
// resume is deleted, the Must-have list falls back to the profile's skills and the sample list, with a link to upload one.
// Run with: node --test tools/fit-skills-noline.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent } from "./account-harness.mjs";

const RESUME = { lines: ["Ann Lee", "Product Designer", "Designed onboarding flows at Acme"], fileName: "ann.pdf" };
openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": () => json(200, { profile: { name: "Ann Lee", skills: ["Kotlin"] }, resume: RESUME, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }),
  "DELETE /api/me/state/resume": () => json(204, null),
});
await import("../seekfolio-site/app.js");
await settle();
const names = () => $$('main [data-a="skill"]').map((b) => b.textContent.trim());
const type = (text) => { const i = $("#fit-newskill"); i.value = text; i.dispatchEvent(new window.Event("input", { bubbles: true })); };

test("no skills line: the skill is added as a last line 'Skills: <skill>'", async () => {
  location.hash = "#/profile/fit"; await settle();
  await click($('[data-a="tourclose"]'));
  assert.match($("main").textContent, /You have 1 skill in your resume\./);
  await click($('[data-a="addskill"]')); type("Service design");
  await click($('[data-a="fitskillresume"]')); await click($('[data-a="fitskilladd"]'));
  const puts = sent("PUT", "/api/me/state/resume").map((c) => JSON.parse(c.body));
  assert.equal(puts.length, 1);
  assert.deepEqual(puts[0], { lines: [...RESUME.lines, "Skills: Service design"], fileName: "ann.pdf" });
});

test("no resume: the profile's skills and the sample list, with a link to upload a resume", async () => {
  location.hash = "#/profile/settings"; await settle();
  await click($('[data-a="resumedelask"]')); await click($('.modal [data-a="resumedelete"]'));
  location.hash = "#/profile/fit"; await settle();
  assert.deepEqual(names(), ["Kotlin", "Figma", "Design systems", "Prototyping", "Accessibility (WCAG)", "Usability testing", "Service design"]);
  const link = $$("main a").find((a) => a.textContent === "Upload your resume to list your own skills");
  assert.ok(link); assert.equal(link.getAttribute("href"), "#/profile/settings");
  await click($('[data-a="addskill"]'));
  assert.equal($('[data-a="fitskillresume"]'), null, "no resume, so no 'Also add to my resume'");
  await tick(1200);
});
