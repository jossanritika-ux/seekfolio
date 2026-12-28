// The demo (the dev user, not a real account) keeps the sample Must-have list; Widen filters counts from the loaded list
// without any extra request; and fitFor matches a custom must-have skill as a whole word in the posting's loaded text, or
// says "not stated" until the text is there. Run with: node --test tools/fit-skills-demo.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, calls } from "./account-harness.mjs";

openApp({ legacy: { country: "DE", fitTourSeen: true } });
server.handle = standardServer({ "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }) });
await import("../seekfolio-site/app.js");
await settle();
const { fitFor } = await import("../seekfolio-site/live.js");
const { customSkillRe, builtInSkill } = await import("../seekfolio-site/skill-patterns.js");

test("demo: the Must-have list is the sample list, as before, and no tutorial on a browser that has seen it", async () => {
  location.hash = "#/profile/fit"; await settle();
  assert.equal($("[data-tour]"), null);
  assert.deepEqual($$('main [data-a="skill"]').map((b) => [b.textContent.trim(), b.getAttribute("aria-checked")]),
    [["Figma", "true"], ["Design systems", "false"], ["Prototyping", "false"], ["Accessibility (WCAG)", "false"], ["Usability testing", "false"]]);
  assert.match($("main").textContent, /1 selected/);
  assert.doesNotMatch($("main").textContent, /Upload your resume to list your own skills/);
});

test("demo widen filters: counts come from the loaded list, with no extra request, and Undo restores", async () => {
  location.hash = "#/jobs"; await settle(); await tick(500); await settle();
  assert.match($("main").textContent, /No jobs match all your rules/);
  assert.deepEqual($$('main [data-a="widen"]').map((b) => b.textContent.trim()), ["Show all job titles · 0 postings", "Any location · 1 posting"]);
  assert.equal(calls.filter((c) => c.path === "/api/jobs/search").length, 0);
  await click($('main [data-a="widen"][data-v="place"]'));
  assert.doesNotMatch($("main").textContent, /No jobs match all your rules/);
  assert.match($("main").textContent, /Product Designer/);
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).country, "");
  await click($('.toast [data-a="undo"]'));
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).country, "DE");
  assert.match($("main").textContent, /No jobs match all your rules/);
});

test("the list is not empty: no widen panel", async () => {
  await click($('main [data-a="widen"][data-v="place"]'));
  assert.equal($('main [data-a="widen"]'), null);
});

const S = { level: "Senior", exp: "5 years", loc: "Remote or hybrid", salary: "$1", skills: {} };
const job = { title: "Data Scientist", location: "Remote", workplace: "remote", signals: { yearsRequired: null, skills: ["SQL"], sponsorship: null } };
const skillRule = (skills, text, j = job) => fitFor(j, { ...S, skills }, false, text).rules.find((r) => r.name === "Must-have skills");

test("fitFor: a custom skill is a whole word in the loaded text; without the text it is not stated", () => {
  assert.equal(skillRule({ R: true }, "Statistics in R and SQL.").state, "fit");
  assert.equal(skillRule({ R: true }, "We use React.").state, "miss");
  assert.equal(skillRule({ R: true }, "We use React.").detail, "R not mentioned");
  assert.equal(skillRule({ R: true }, undefined).state, "unknown");
  assert.match(skillRule({ R: true }, undefined).detail, /open the posting/);
  assert.equal(skillRule({ Scientist: true }, undefined).state, "fit", "the title is always there");
  assert.equal(skillRule({ sql: true, R: true }, undefined).state, "unknown", "a built-in skill in any case reads the signals");
  assert.equal(skillRule({ Figma: true, R: true }, "R").state, "miss", "a missing built-in skill is a miss");
  assert.equal(skillRule({}, undefined).state, "fit");
});

test("custom skills: special characters are literal and word edges hold", () => {
  const has = (skill, text) => customSkillRe(skill).test(text);
  assert.equal(has("C++", "Modern C++ code"), true); assert.equal(has("C++", "C and C#"), false);
  assert.equal(has("Node.js", "Node.js services"), true); assert.equal(has("Node.js", "Nodexjs"), false);
  assert.equal(has("a.*b", "a anything b"), false); assert.equal(has("100%", "100% remote"), true);
  assert.equal(has("Service design", "service\ndesign"), true); assert.equal(has("Go", "Google"), false);
  assert.equal(has("(x)", "the (x) value"), true); assert.equal(has("a/b", "an a/b split"), true);
  assert.equal(builtInSkill("figma"), "Figma"); assert.equal(builtInSkill("Kotlin"), null);
});
