// Tests for the Country > State > City filters, the dynamic board count and the work-mode-only Location rule (Task 23).
// Run with: node --test tools/place-filter.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
//
// Part 1 tests the pure helpers in seekfolio-site/job-fields.js and fitFor().
// Part 2 loads the real app.js in jsdom and drives the three dropdowns with the keyboard.
import { test } from "node:test";
import assert from "node:assert/strict";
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

const place = (country, region, city) => ({ country, region, city });
const job = (id, company, places, extra = {}) => ({
  id, title: "Product Designer", company, location: "x", posted: "2026-12-19", text: "design", url: "https://example.com/" + id,
  country: places[0]?.country ?? null, countries: [...new Set(places.map((p) => p.country))], places, ...extra,
});
const JOBS = [
  job("sea", "Stripe", [place("US", "Washington", "Seattle")]),
  job("bel", "Ramp", [place("US", "Washington", "Bellevue")]),
  job("nyc", "Figma", [place("US", "New York", "New York")]),
  job("ber", "Notion", [place("DE", "Berlin", "Berlin")]),
  job("multi", "Expedia", [place("US", "Washington", "Seattle"), place("DE", null, "Munich")]),
  job("us-only", "Linear", [place("US", null, null)]),
  job("none", "Reddit", [], { country: null, countries: [] }),
  { id: "old", title: "Product Designer", company: "Asana", location: "Remote", country: "US", posted: "2026-12-19", text: "design", url: "https://example.com/old" }, // API without places
];
let boardCount = 31;
globalThis.fetch = async () => ({ ok: true, status: 200, json: async () => ({ jobs: JOBS, failedSources: [], fetchedAt: null, ...(boardCount === undefined ? {} : { boardCount }) }) });
window.fetch = globalThis.fetch;

const { regionOptions, cityOptions, placeOk } = await import("../seekfolio-site/job-fields.js");
const { fitFor } = await import("../seekfolio-site/live.js");

const names = (opts) => opts.map((o) => o.name);

test("regionOptions: distinct regions of the chosen country, sorted; none without a country", () => {
  assert.deepEqual(names(regionOptions(JOBS, "US")), ["New York", "Washington"]);
  assert.deepEqual(names(regionOptions(JOBS, "de")), ["Berlin"]);
  assert.deepEqual(regionOptions(JOBS, ""), []);
  assert.deepEqual(regionOptions(JOBS, "IN"), []);
});

test("cityOptions: cities of the chosen state, or of the whole country with no state", () => {
  assert.deepEqual(names(cityOptions(JOBS, "US", "Washington")), ["Bellevue", "Seattle"]);
  assert.deepEqual(names(cityOptions(JOBS, "US", "washington")), ["Bellevue", "Seattle"]);
  assert.deepEqual(names(cityOptions(JOBS, "US", "")), ["Bellevue", "New York", "Seattle"]);
  assert.deepEqual(names(cityOptions(JOBS, "DE", "")), ["Berlin", "Munich"]);
  assert.deepEqual(cityOptions(JOBS, "", "Washington"), []);
});

test("placeOk: strict at every level; jobs without places are hidden once anything is chosen", () => {
  const byId = Object.fromEntries(JOBS.map((j) => [j.id, j]));
  const ids = (sel) => JOBS.filter((j) => placeOk(j, sel)).map((j) => j.id);
  assert.equal(ids({}).length, JOBS.length, "All shows everything");
  assert.deepEqual(ids({ country: "US" }), ["sea", "bel", "nyc", "multi", "us-only", "old"]);
  assert.deepEqual(ids({ country: "US", region: "Washington" }), ["sea", "bel", "multi"]);
  assert.deepEqual(ids({ country: "US", region: "Washington", city: "Seattle" }), ["sea", "multi"]);
  assert.deepEqual(ids({ country: "US", city: "Seattle" }), ["sea", "multi"]);
  assert.equal(placeOk(byId.multi, { country: "DE", region: "Washington" }), false, "region of another place does not count");
  assert.equal(placeOk(byId.multi, { country: "DE", city: "Seattle" }), false, "city of another country does not count");
  assert.equal(placeOk(byId.multi, { country: "DE", city: "Munich" }), true);
  assert.equal(placeOk(byId.none, { country: "US" }), false);
  assert.equal(placeOk(byId["us-only"], { country: "US", region: "Washington" }), false, "a place with no region fails a state");
  assert.equal(placeOk(byId.old, { country: "US", region: "Washington" }), false, "no places: only the country is known");
  assert.equal(placeOk(byId.sea, { country: "", region: "Washington" }), true, "a state counts only with a country");
});

test("fitFor Location: work mode only; where the job is no longer matters", () => {
  const S = { level: "Senior", exp: "5 years", salary: "$150,000", skills: {}, loc: "" };
  const loc = (mode, location, workplace) => fitFor({ title: "Product Designer", text: "", location, workplace }, { ...S, loc: mode }, false).rules.find((r) => r.name === "Location");
  assert.equal(loc("Hybrid", "Berlin", "Hybrid").state, "fit");
  assert.equal(loc("Hybrid", "Seattle", "Remote").state, "miss");
  assert.equal(loc("Hybrid", "Seattle", "").state, "unknown");
  assert.equal(loc("Remote or hybrid", "London, United Kingdom", "Remote").state, "fit", "no more 'outside the US' miss");
  assert.equal(loc("Remote only", "Toronto", "Remote").detail, "Toronto · Remote");
  assert.equal(loc("On-site", "Seattle", "On-site").state, "fit");
});

// ---- Part 2: the real app ----
await import("../seekfolio-site/app.js");
const $ = (s) => document.querySelector(s);
const tick = () => new Promise((r) => setTimeout(r, 20));
const key = (el, k) => el.dispatchEvent(new window.KeyboardEvent("keydown", { key: k, bubbles: true, cancelable: true }));
const type = (el, v) => { el.value = v; el.dispatchEvent(new window.Event("input", { bubbles: true })); };
const jobIds = () => [...document.querySelectorAll('[data-a="liveopen"][data-v]')].map((e) => e.dataset.v).filter((v, i, a) => a.indexOf(v) === i);
const toggle = (k) => $(`[data-a="ddtoggle"][data-v="${k}"]`);
const saved = () => JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));
const pick = async (k, text) => { toggle(k).click(); await tick(); type($('[role="combobox"]'), text); await tick(); key($('[role="combobox"]'), "Enter"); await tick(); };
const options = async (k) => { toggle(k).click(); await tick(); const o = [...document.querySelectorAll(`#dd-${k} [role=option]`)].map((e) => e.textContent); key($('[role="combobox"]'), "Escape"); await tick(); return o; };

test("State and City sit right after Country, look like Level, and are disabled until a country is chosen", async () => {
  location.hash = "#/profile/fit"; await tick(); await tick();
  const labels = [...document.querySelectorAll(".field-label")].map((l) => l.textContent);
  assert.ok(labels.indexOf("State") === labels.indexOf("Country") + 1 && labels.indexOf("City") === labels.indexOf("Country") + 2, labels.join());
  for (const k of ["region", "city"]) {
    assert.equal(toggle(k).className, toggle("level").className, "same control look as Level");
    assert.equal(toggle(k).disabled, true);
  }
  assert.equal(toggle("region").textContent, "All states");
  assert.equal(toggle("city").textContent, "All cities");
});

test("Cascade: options follow the choice above, and a change above resets what is below", async () => {
  await pick("country", "united");
  assert.equal(toggle("region").disabled, false);
  assert.deepEqual(await options("region"), ["All states", "New York", "Washington"]);
  assert.deepEqual(await options("city"), ["All cities", "Bellevue", "New York", "Seattle"]);

  await pick("region", "wash");
  assert.equal(toggle("region").textContent, "Washington");
  assert.deepEqual(await options("city"), ["All cities", "Bellevue", "Seattle"]);
  await pick("city", "seat");
  assert.equal(toggle("city").textContent, "Seattle");
  assert.deepEqual([saved().country, saved().region, saved().city], ["US", "Washington", "Seattle"], "persisted like Country");

  await pick("region", "new york"); // changing State resets City
  assert.equal(toggle("city").textContent, "All cities");
  assert.deepEqual([saved().region, saved().city], ["New York", ""]);

  await pick("region", "all"); // option 0 clears the State
  assert.equal(toggle("region").textContent, "All states");
  await pick("city", "bell");
  await pick("country", "germany"); // changing Country resets State and City
  assert.deepEqual([saved().country, saved().region, saved().city], ["DE", "", ""]);
  assert.equal(toggle("region").textContent, "All states");
  assert.equal(toggle("city").textContent, "All cities");
});

test("Jobs list: each level narrows strictly; All shows every job, including those without places", async () => {
  const shown = async () => { location.hash = "#/jobs"; await tick(); await tick(); const ids = jobIds().sort(); location.hash = "#/profile/fit"; await tick(); return ids; };
  assert.deepEqual(await shown(), ["ber", "multi"]); // Germany from the previous test
  await pick("country", "united");
  assert.deepEqual(await shown(), ["bel", "multi", "nyc", "old", "sea", "us-only"]);
  await pick("region", "wash");
  assert.deepEqual(await shown(), ["bel", "multi", "sea"]);
  await pick("city", "seat");
  assert.deepEqual(await shown(), ["multi", "sea"]);
  await pick("country", "all");
  assert.deepEqual(await shown(), ["bel", "ber", "multi", "nyc", "none", "old", "sea", "us-only"].sort());
  assert.equal(toggle("region").disabled, true);
});

test("Jobs page: the board count comes from the API, or from the distinct companies when it is absent", async () => {
  location.hash = "#/jobs"; await tick(); await tick();
  assert.match($(".wrap > p").textContent, /^Real postings from 31 company job boards\./);
  boardCount = undefined;
  $('[data-a="livereload"]').click(); await tick(); await tick();
  assert.match($(".wrap > p").textContent, /^Real postings from 8 company job boards\./);
});

test("Location options: 'Seattle / Hybrid' is now 'Hybrid'", async () => {
  location.hash = "#/profile/fit"; await tick();
  toggle("loc").click(); await tick();
  const opts = [...document.querySelectorAll(".dd-opt")].map((o) => o.textContent);
  assert.ok(opts.includes("Hybrid") && !opts.some((o) => /seattle/i.test(o)), opts.join());
});
