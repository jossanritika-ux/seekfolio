// The deal-breakers under "More rules" hide postings entirely: in the list the page filters itself (the demo, and any
// server without /api/jobs/search), in Today's top matches and in the "Popping up now" row, whose steps widen the titles
// and the place but never the deal-breakers. Widen filters offers "Turn off deal-breakers" with Undo. The agency list
// is the same as the server's. Run with: node --test tools/deal-breakers.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, calls } from "./account-harness.mjs";

const ago = (hours) => new Date(Date.now() - hours * 36e5).toISOString();
const PAY = { min: 150000, max: 150000, currency: "USD", period: "YEAR" };
const job = (id, hours, extra = {}) => ({ id, title: "Product Designer", company: "Co " + id, location: "Seattle, WA", workplace: "Remote", country: "US", countries: ["US"], places: [{ country: "US", region: "Washington", city: "Seattle" }], posted: ago(hours), url: "https://example.com/" + id, salary: null, pay: PAY, signals: { yearsRequired: null, skills: [], sponsorship: null }, ...extra });
const JOBS = [
  job("remote", 1), job("onsite", 2, { workplace: "On-site" }), job("hybrid", 3, { workplace: "Hybrid" }), job("unknown", 4, { workplace: "" }),
  job("nopay", 5, { pay: null }), job("single", 6, { pay: { min: 40, max: 40, currency: "EUR", period: "HOUR" } }),
  job("agency", 7, { company: "robert  half" }), job("haystack", 8, { company: "Haystack" }),
];
const ALL = JOBS.map((j) => j.id);

openApp({ legacy: { country: "US", fitTourSeen: true } });
server.handle = standardServer({
  "GET /api/me": json(200, { id: "dev", email: "dev@seekfolio.local", alertFrequency: "OFF", csrf: "tok-dev" }),
  "GET /api/jobs": json(200, { jobs: JOBS, failedSources: [], fetchedAt: null }),
});
await import("../seekfolio-site/app.js");
await settle();
const { STAFFING_AGENCIES, isAgency, onsiteOnly, hasPay, passesDealBreakers } = await import("../seekfolio-site/deal-breakers.js");

const main = () => $("main").textContent;
const listIds = () => [...new Set($$("main .jobcard").map((c) => c.dataset.v))];
const fit = async () => { location.hash = "#/profile/fit"; await settle(); };
async function toggle(...keys) {
  await fit();
  if (!$('[data-a="moreRule"]')) await click($('[data-a="more"]'));
  for (const k of keys) await click($(`[data-a="moreRule"][data-v="${k}"]`));
}
async function jobsPage() { location.hash = "#/jobs"; await settle(); await tick(500); await settle(); }
async function today() {
  location.hash = "#/today"; await settle();
  const top = [...new Set($$('main section.panel [data-a="liveopen"]').map((e) => e.dataset.v))];
  const ladder = [...new Set($$('section.bubbles .bubble[data-a="liveopen"]:not([aria-hidden])').map((e) => e.dataset.v))];
  return { top, ladder };
}

test("the agency list is the server's, has no repeats and matches whole names only", () => {
  const java = readFileSync(new URL("../seekfolio-api/src/main/java/design/seekfolio/jobs/DealBreakers.java", import.meta.url), "utf8");
  const block = java.match(/AGENCIES = List\.of\(([^;]*)\);/)[1];
  assert.deepEqual([...block.matchAll(/"([^"]+)"/g)].map((m) => m[1]), STAFFING_AGENCIES);
  assert.equal(new Set(STAFFING_AGENCIES.map((n) => n.toLowerCase())).size, STAFFING_AGENCIES.length);
  assert.equal(isAgency("HAYS"), true); assert.equal(isAgency(" Robert   Half "), true);
  assert.equal(isAgency("Haystack"), false); assert.equal(isAgency("Robert Half Ventures"), false); assert.equal(isAgency(null), false);
});

test("on-site only and stated pay are read as the server reads them", () => {
  assert.equal(onsiteOnly({ location: "Austin (Onsite)", workplace: "" }), true);
  assert.equal(onsiteOnly({ location: "Seattle", workplace: "on-site" }), true);
  assert.equal(onsiteOnly({ location: "Seattle", workplace: "Hybrid" }), false);
  assert.equal(onsiteOnly({ location: "Remote or on-site", workplace: "" }), false);
  assert.equal(onsiteOnly({ location: "Seattle", workplace: "" }), false, "unknown is kept");
  assert.equal(hasPay({ pay: null, salary: { min: 1, max: 1 } }), true); assert.equal(hasPay({ pay: null, salary: null }), false);
  assert.equal(passesDealBreakers({ company: "Hays", location: "x", workplace: "On-site", pay: null }, {}), true, "nothing on hides nothing");
});

test("the fit rules: the boxes keep their place, the on-site one says what it can know, and a muted line says what they do", async () => {
  await fit();
  assert.match(main(), /Deal-breakers hide postings entirely\./);
  await click($('[data-a="more"]'));
  assert.deepEqual($$('[data-a="moreRule"]').map((b) => [b.dataset.v, b.textContent.trim()]),
    [["onsite", "Hide on-site-only jobs"], ["nosalary", "Hide jobs with no salary listed"], ["agency", "Hide staffing agencies"]]);
  assert.doesNotMatch(main(), /5 days/);
});

test("with no deal-breaker on, every posting shows and nothing says any are on", async () => {
  await jobsPage();
  assert.deepEqual(listIds().sort(), [...ALL].sort());
  assert.doesNotMatch(main(), /deal-breakers? on/);
  const t = await today();
  assert.equal(t.top.length, 5);
  for (const id of ["onsite", "nopay", "agency"]) assert.ok(t.ladder.includes(id), id);
});

test("each deal-breaker hides its postings in the Jobs list, and the header counts them", async () => {
  await toggle("onsite");
  await jobsPage();
  assert.deepEqual(listIds().sort(), ALL.filter((id) => id !== "onsite").sort(), "hybrid, remote and unknown are kept");
  assert.match(main(), /7 postings · 1 deal-breaker on\./);
  await toggle("nosalary", "agency");
  await jobsPage();
  assert.deepEqual(listIds().sort(), ["haystack", "hybrid", "remote", "single", "unknown"]);
  assert.match(main(), /5 postings · 3 deal-breakers on\./);
  assert.equal(calls.filter((c) => c.path === "/api/jobs/search").length, 0, "the demo filters the loaded list");
});

test("Today's top matches and the Popping up now row leave them out too", async () => {
  const t = await today();
  for (const gone of ["onsite", "nopay", "agency"]) {
    assert.ok(!t.top.includes(gone), `${gone} not in top matches`);
    assert.ok(!t.ladder.includes(gone), `${gone} not in the row`);
  }
  assert.ok(t.ladder.includes("remote") && t.top.includes("remote"));
});

test("the row's widest step still keeps the deal-breakers", async () => {
  await toggle("onsite", "nosalary", "agency"); // all off
  await fit(); await click($('[data-a="moreRule"][data-v="agency"]'));
  for (const t of ["Product Designer", "UX Designer", "Manager"]) await click($(`[data-a="title"][data-v="${t}"]`)); // Manager only: no posting has it
  const t = await today();
  assert.ok(t.ladder.length, "the row widened to postings");
  assert.ok(!t.ladder.includes("agency"), "but not to the one a deal-breaker hides");
  assert.match($("section.bubbles").textContent, /all new jobs/);
  for (const t of ["Product Designer", "UX Designer", "Manager"]) { await fit(); await click($(`[data-a="title"][data-v="${t}"]`)); }
});

test("Widen filters offers Turn off deal-breakers with its count, and Undo turns them back on", async () => {
  await fit();
  for (const k of ["onsite", "nosalary"]) await click($(`[data-a="moreRule"][data-v="${k}"]`)); // all three on
  location.hash = "#/jobs"; await settle();
  const q = $('main input[data-a="query"]'); q.value = "robert"; q.dispatchEvent(new window.Event("input", { bubbles: true })); await settle(); await tick(500); await settle();
  assert.match(main(), /No jobs match all your rules/);
  assert.match(main(), /3 deal-breakers on: they hide postings entirely/);
  const deal = $('main [data-a="widen"][data-v="deal"]');
  assert.equal(deal.textContent.trim(), "Turn off deal-breakers · 1 posting");
  await click(deal);
  assert.match($(".toast").textContent, /Deal-breakers turned off\./);
  assert.deepEqual(listIds(), ["agency"]);
  assert.deepEqual(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).moreRules, { onsite: false, nosalary: false, agency: false });
  await click($('.toast [data-a="undo"]'));
  assert.deepEqual(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).moreRules, { onsite: true, nosalary: true, agency: true });
  assert.match(main(), /No jobs match all your rules/);
  assert.equal(calls.filter((c) => c.path === "/api/jobs/search").length, 0);
});
