// Tailoring an uploaded resume (signed-in account): the real app.js in jsdom, with a made-up resume whose skills section the
// first tailoring code could not find, and a growth posting. Also the LinkedIn search links built from that resume, and an old
// imported Connections.csv left in the browser being dropped. Run with: node --test tools/tailor-resume.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, calls } from "./account-harness.mjs";
import { RESUME, POSTING } from "../seekfolio-site/tests/fixtures/synthetic-resume.mjs";

const JOB = { id: "g1", title: "Product Designer, Growth", company: "Acme Labs", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/g1", salary: null, signals: { yearsRequired: null, skills: ["Figma", "SQL"], sponsorship: null } };
const OLD_CONN = { file: "Connections.csv", list: [{ n: "Sam Ortiz", t: "Designer", c: "Acme Labs", u: "https://www.linkedin.com/in/sam" }] };

openApp({ legacy: { blank: true, conn: OLD_CONN, liNone: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Alex Example", skills: ["Figma"] }, resume: { lines: RESUME, fileName: "alex.pdf", updatedAt: "2026-12-27T10:00:00Z" }, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
  "GET /api/jobs": json(200, { jobs: [JOB], failedSources: [], fetchedAt: null }),
  "GET /api/jobs/g1": json(200, { id: "g1", text: POSTING }),
});
await import("../seekfolio-site/app.js");
await settle();
location.hash = "#/live/g1"; await settle(); await tick(100);

const text = () => $("main").textContent.replace(/\s+/g, " ");
const preview = () => $$(".resume-paper .ln").map((e) => e.textContent);
const words = (lines) => lines.join(" ").split(/[\s,;|·•]+/).filter(Boolean).sort();
const changeTitles = () => $$("article.chg .eyebrow:first-child").map((e) => e.textContent);
const goTailor = async () => { location.hash = "#/tailor"; await settle(); };

test("an old Connections.csv import in this browser is dropped on load", () => {
  const saved = JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));
  assert.equal(saved.conn, undefined);
  assert.equal(saved.liNone, undefined);
});

test("the Tailor page suggests changes for a resume the first code found nothing in", async () => {
  await goTailor();
  assert.doesNotMatch(text(), /nothing in your resume to reword/);
  const titles = changeTitles();
  assert.ok(titles.some((t) => /Skills order/.test(t)), titles.join("|"));
  assert.ok(titles.some((t) => /Line order/.test(t)), titles.join("|"));
  assert.match($("article.chg .eyebrow").textContent, /Change 01/);
  // This server has no keyword endpoint (404): the page asked once and fell back silently to the skill patterns.
  assert.deepEqual(calls.filter((c) => c.path.endsWith("/keywords")).map((c) => `${c.method} ${c.path}`), ["GET /api/jobs/g1/keywords"]);
  assert.doesNotMatch(text(), /Keywords from this posting/);
});

test("the header counts agree with the posting, the resume and the lists", async () => {
  const named = text().match(/The posting names (\d+) skills? SeekFolio checks for; your resume shows (\d+)\./);
  assert.ok(named, text().slice(0, 600));
  const [, m, n] = named.map(Number);
  assert.ok(m >= 14, `a growth posting names many skills, saw ${m}`);
  const confirmList = $$('[data-a="skillhave"]').map((b) => b.dataset.v);
  assert.equal(confirmList.length, m - n, "every skill the resume lacks is offered");
  const head = text().match(/(\d+) suggested changes? · (\d+) skills? to confirm/);
  assert.equal(+head[1], $$("article.chg").length);
  assert.equal(+head[2], confirmList.length);
  for (const must of ["SQL", "Growth", "Product analytics", "HTML/CSS/JavaScript", "AI tools", "Enterprise software"]) assert.ok(confirmList.includes(must), `${must} to confirm`);
  for (const have of ["Figma", "Prototyping", "Design systems", "Usability testing", "Mentoring"]) assert.ok(!confirmList.includes(have), `${have} already in the resume`);
});

test("a move-up suggestion swaps two lines of one section and says so", async () => {
  const card = $$("article.chg").find((c) => /Line order/.test(c.textContent));
  assert.match(card.textContent, /Swaps two lines of the same section/);
  assert.match(card.textContent, /No line is added, deleted or reworded/);
  const [before, after] = [...card.querySelectorAll("p")].map((p) => p.textContent);
  assert.equal(before, RESUME[7]);
  assert.equal(after, RESUME[10]);
  assert.ok(RESUME.indexOf(before) > RESUME.lastIndexOf("EXPERIENCE") && RESUME.indexOf(after) < RESUME.indexOf("EDUCATION"));
});

test("Accept applies a swap and the skills order: no line dropped, no word changed", async () => {
  assert.deepEqual(preview(), RESUME, "the preview starts as the upload");
  for (let guard = 0; guard < 10 && $('[data-a="accept"]:not(.primary)'); guard++) await click($('[data-a="accept"]:not(.primary)'));
  const out = preview();
  assert.equal(out.length, RESUME.length);
  const rest = (lines) => lines.filter((_, i) => i !== 16).sort();
  assert.deepEqual(rest(out), rest(RESUME), "the same lines, apart from the skills line");
  assert.deepEqual(words(out), words(RESUME));
  assert.deepEqual([out[7], out[10], out[8], out[11]], [RESUME[10], RESUME[7], RESUME[11], RESUME[8]], "two swaps");
  assert.equal(out[16], "Figma, Prototyping, Sketch, Design systems, Usability testing");
  for (const i of [0, 1, 2, 3, 4, 5, 6, 9, 12, 13, 14, 15]) assert.equal(out[i], RESUME[i], `line ${i} unchanged`);
});

test("Skip leaves the resume as uploaded, and Word and PDF read the same text", async () => {
  for (let guard = 0; guard < 10 && $('[data-a="undochg"]'); guard++) await click($('[data-a="undochg"]'));
  for (let guard = 0; guard < 10 && $('[data-a="reject"]:not(.primary)'); guard++) await click($('[data-a="reject"]:not(.primary)'));
  assert.deepEqual(preview(), RESUME);
  assert.equal($('[data-a="dlresume"]').disabled, false);
  const before = calls.length;
  await click($('[data-a="dlresume"]'));
  assert.equal(calls.length, before, "no request is made to build the file");
});

test("confirming a skill adds it only to the skills line, never to the experience", async () => {
  for (let guard = 0; guard < 10 && $('[data-a="undochg"]'); guard++) await click($('[data-a="undochg"]'));
  await click($('[data-a="skillhave"][data-v="SQL"]'));
  for (let guard = 0; guard < 10 && $('[data-a="accept"]:not(.primary)'); guard++) await click($('[data-a="accept"]:not(.primary)'));
  const out = preview();
  assert.equal(out[16], "Figma, Prototyping, Sketch, Design systems, Usability testing, SQL");
  assert.deepEqual(words(out.filter((_, i) => i !== 16)), words(RESUME.filter((_, i) => i !== 16)));
  await click($('[data-a="skillno"][data-v="Growth"]'));
  assert.ok(!preview().join(" ").includes("Growth"));
});

test("the job's People page opens LinkedIn searches in the user's own account, with no file import", async () => {
  location.hash = "#/live/g1"; await settle();
  await click($('[data-a="people"]'));
  const sheet = $(".sheet");
  assert.doesNotMatch(sheet.textContent, /Connections\.csv|Choose Connections|Use sample data|from your LinkedIn import/);
  assert.equal(sheet.querySelectorAll('input[type="file"]').length, 0);
  const links = [...sheet.querySelectorAll("a[href*='linkedin.com/search']")].map((a) => [a.closest(".row").textContent.replace("Open ↗", "").trim(), a.getAttribute("href"), a.getAttribute("target"), a.getAttribute("rel")]);
  const base = "https://www.linkedin.com/search/results/people/?keywords=";
  assert.deepEqual(links.map(([l, h]) => [l, h]), [
    ["People at Acme Labs", `${base}Acme%20Labs`],
    ["Your 2nd connections at Acme Labs", `${base}Acme%20Labs&network=%5B%22S%22%5D`],
    ["University of Washington alumni at Acme Labs", `${base}University%20of%20Washington%20Acme%20Labs`],
    ["Northwind Apps alumni at Acme Labs", `${base}Northwind%20Apps%20Acme%20Labs`],
  ]);
  for (const [, , target, rel] of links) { assert.equal(target, "_blank"); assert.equal(rel, "noopener noreferrer"); }
  assert.doesNotMatch(sheet.textContent, /Outline Systems/);
});

test("Settings no longer asks for a Connections.csv", async () => {
  location.hash = "#/profile/accounts"; await settle();
  assert.match(text(), /LinkedIn searches/);
  assert.match(text(), /SeekFolio does not read LinkedIn and uploads nothing/);
  assert.match(text(), /University of Washington · Northwind Apps/);
  assert.doesNotMatch(text(), /Connections\.csv|Add file|Update file/);
  assert.equal($$('input[data-a="csvfile"]').length, 0);
});
