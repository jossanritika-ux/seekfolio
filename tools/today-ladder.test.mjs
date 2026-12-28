// Tests for the Today page's "Popping up now" row: it widens step by step until it has postings,
// and the heading and a short note say what it shows. Loads the real app.js in jsdom.
// Run with: node --test tools/today-ladder.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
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

// The tester's profile: design titles, United States, Washington. "gone" is marked Not interested.
localStorage.setItem("seekfolio-prototype-v2", JSON.stringify({ country: "US", region: "Washington", jobState: { gone: "hidden" } }));

const ago = (hours) => new Date(Date.now() - hours * 36e5).toISOString();
const job = (id, title, hours, places) => ({
  id, title, company: "Co " + id, location: "x", posted: ago(hours), text: "", url: "https://example.com/" + id,
  country: places[0]?.country ?? null, countries: [...new Set(places.map((p) => p.country))], places,
});
const WA = [{ country: "US", region: "Washington", city: "Seattle" }], NY = [{ country: "US", region: "New York", city: "New York" }], DE = [{ country: "DE", region: "Berlin", city: "Berlin" }];

let JOBS = [];
globalThis.fetch = async () => ({ ok: true, status: 200, json: async () => ({ jobs: JOBS, failedSources: [], fetchedAt: null, boardCount: 3 }) });
window.fetch = globalThis.fetch;

await import("../seekfolio-site/app.js");
const $ = (s) => document.querySelector(s);
const tick = () => new Promise((r) => setTimeout(r, 20));
async function today(jobs) {
  JOBS = jobs;
  location.hash = "#/jobs"; await tick(); await tick();
  $('[data-a="livereload"]').click(); await tick(); await tick();
  location.hash = "#/today"; await tick(); await tick();
  const row = $("section.bubbles");
  return {
    span: row.querySelector("h2 span").textContent, aria: row.getAttribute("aria-label"),
    note: row.querySelector(".bubble-note")?.textContent ?? "", none: row.querySelector(".bubble-none")?.textContent ?? "",
    ids: [...row.querySelectorAll('.bubble[data-a="liveopen"]:not([aria-hidden])')].map((e) => e.dataset.v).filter((v, i, a) => a.indexOf(v) === i),
  };
}

test("step 1: postings from the last 24 hours win over older ones", async () => {
  const r = await today([job("old", "Product Designer", 72, WA), job("new", "Product Designer", 3, WA), job("newer", "UX Designer", 1, WA)]);
  assert.equal(r.span, "· last 24 hours");
  assert.deepEqual(r.ids, ["newer", "new"], "newest first, 24 hours only");
  assert.equal(r.note, "");
});

test("step 2: nothing in 24 hours, so the last 7 days for your titles and place", async () => {
  const r = await today([job("a", "Product Designer", 30, WA), job("b", "Product Designer", 100, WA), job("ny", "Product Designer", 5, NY), job("ancient", "Product Designer", 200, WA)]);
  assert.equal(r.span, "· last 7 days");
  assert.deepEqual(r.ids, ["a", "b"]);
  assert.equal(r.note, "");
});

test("step 3: none in Washington but some in the US, so the country only, with a note", async () => {
  const r = await today([job("ny", "Product Designer", 50, NY), job("de", "Product Designer", 5, DE), job("eng", "Software Engineer", 2, WA)]);
  assert.equal(r.span, "· last 7 days · United States");
  assert.equal(r.aria, "Jobs from the last 7 days · United States");
  assert.equal(r.note, "None in Washington yet, so showing the United States.");
  assert.deepEqual(r.ids, ["ny"]);
});

test("step 4: none in the US, so any location", async () => {
  const r = await today([job("de", "Product Designer", 5, DE), job("eng", "Software Engineer", 2, WA)]);
  assert.equal(r.span, "· last 7 days · all locations");
  assert.equal(r.note, "None in Washington or the United States yet, so showing all locations.");
  assert.deepEqual(r.ids, ["de"]);
});

test("step 5: no matching titles, so all new postings, your place first", async () => {
  const placed = await today([job("eng", "Software Engineer", 40, WA), job("pm", "Product Manager", 2, DE)]);
  assert.equal(placed.span, "· last 7 days · all new jobs");
  assert.equal(placed.note, "Nothing new for your job titles, so showing all new postings.");
  assert.deepEqual(placed.ids, ["eng"]);
  const anywhere = await today([job("pm", "Product Manager", 2, DE), job("eng", "Software Engineer", 9, NY)]);
  assert.equal(anywhere.span, "· last 7 days · all new jobs");
  assert.deepEqual(anywhere.ids, ["pm", "eng"]);
});

test("step 6: no postings at all in the last 7 days keeps the empty message", async () => {
  const r = await today([job("ancient", "Product Designer", 200, WA)]);
  assert.equal(r.span, "· last 7 days");
  assert.match(r.none, /^No postings in the last 7 days\. See all jobs$/);
  assert.deepEqual(r.ids, []);
});

test("hidden jobs never show at any step", async () => {
  assert.deepEqual((await today([job("gone", "Product Designer", 1, WA), job("ok", "Product Designer", 2, WA)])).ids, ["ok"]);
  const r = await today([job("gone", "Product Designer", 1, WA)]);
  assert.match(r.none, /No postings in the last 7 days/, "the only posting is hidden, and no step shows it");
  assert.deepEqual(r.ids, []);
});

test("the row says nothing about how long ago a posting was posted, and shows logos from logoDomain", async () => {
  const r = await today([{ ...job("new", "Product Designer", 3, WA), logoDomain: "zebrawidgets.example" }, job("older", "Product Designer", 20, WA)]);
  const row = document.querySelector("section.bubbles");
  assert.deepEqual(r.ids, ["new", "older"]);
  for (const b of row.querySelectorAll(".bubble")) assert.doesNotMatch(b.textContent, /\bago\b|\b(minute|hour|day)s?\b|\btoday\b/i);
  assert.equal(row.querySelector(".bubble-age"), null);
  assert.match(row.querySelector('.bubble[data-v="new"] .mono img.remote').getAttribute("src"), /domain=zebrawidgets\.example/);
});

test("at most 24 postings", async () => {
  const r = await today(Array.from({ length: 30 }, (_, i) => job("j" + i, "Product Designer", 1 + i / 10, WA)));
  assert.equal(r.ids.length, 24);
  assert.equal(r.ids[0], "j0");
});
