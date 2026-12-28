// The Today page asks the API for only what it shows (POST /api/jobs/today) and never downloads the whole job list
// (GET /api/jobs) when the API answers. Loads the real app.js in jsdom against a fake API that logs every request.
// Run with: node --test tools/today-endpoint.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const dom = new JSDOM(`<!doctype html><html><body><div id="app"></div></body></html>`, { url: "http://localhost:8080/#/today", pretendToBeVisual: true });
const { window } = dom;
for (const k of ["window", "document", "localStorage", "location", "navigator", "DOMParser", "HTMLElement"]) {
  Object.defineProperty(globalThis, k, { value: window[k], configurable: true, writable: true });
}
globalThis.matchMedia = window.matchMedia = () => ({ matches: true, addEventListener() {}, addListener() {} });
globalThis.requestAnimationFrame = () => 0;
window.scrollTo = () => {};
window.HTMLElement.prototype.scrollIntoView = () => {};

localStorage.setItem("seekfolio-prototype-v2", JSON.stringify({ country: "US", region: "Washington", jobState: { gone: "hidden" }, moreRules: { agency: true } }));

const posted = (hours) => new Date(Date.now() - hours * 36e5).toISOString();
const WA = [{ country: "US", region: "Washington", city: "Seattle" }];
const item = (id, company, extra = {}) => ({
  id, company, title: "Product Designer", location: "Seattle, WA", workplace: "Remote", foreign: false, country: "US", countries: ["US"], places: WA,
  posted: posted(30), postedPrecision: "TIMESTAMP", url: "https://example.com/" + id, signals: { yearsRequired: 3, skills: [], sponsorship: null },
  salary: { min: 150000, max: 180000 }, pay: { min: 150000, max: 180000, currency: "USD", period: "YEAR" }, logoDomain: null, ...extra,
});
const TODAY = {
  fetchedAt: "2026-12-27T09:00:00.000Z",
  top: [item("t1", "Zebra Widgets", { logoDomain: "zebrawidgets.example" }), item("t2", "Nodomain Co")],
  popping: { step: "7d-country", items: [item("p1", "Yak Labs", { logoDomain: "yaklabs.example", posted: posted(2) }), item("p2", "Owl Works", { posted: posted(5) })] },
};
const calls = [];
globalThis.fetch = window.fetch = async (path, init = {}) => {
  const method = init.method || "GET";
  calls.push({ method, path: String(path), body: init.body });
  const reply = (status, body) => ({ ok: status < 300, status, json: async () => body });
  if (method === "POST" && path === "/api/jobs/today") return reply(200, TODAY);
  if (path === "/api/me") return reply(200, { csrf: "tok" });
  return reply(200, { jobs: [], failedSources: [], fetchedAt: null, boardCount: 3 });
};

await import("../seekfolio-site/app.js");
const tick = () => new Promise((r) => setTimeout(r, 20));
const $ = (s) => document.querySelector(s), $$ = (s) => [...document.querySelectorAll(s)];
const listReads = () => calls.filter((c) => c.method === "GET" && /^\/api\/jobs(\?|$)/.test(c.path));

test("visiting Today asks for Today's postings only, with the visitor's rules, and never for the whole list", async () => {
  location.hash = "#/today"; await tick(); await tick(); await tick();
  const asks = calls.filter((c) => c.path === "/api/jobs/today");
  assert.ok(asks.length >= 1, "Today asks the new endpoint");
  const body = JSON.parse(asks.at(-1).body);
  assert.equal(body.country, "US");
  assert.equal(body.region, "Washington");
  assert.deepEqual(body.hidden, ["gone"]);
  assert.equal(body.rules.hideAgencies, true);
  assert.ok(Array.isArray(body.titles));
  assert.deepEqual(listReads(), [], "no GET /api/jobs");
});

test("Top matches are the server's, with logos from logoDomain", async () => {
  const rows = $$('.todo button[data-a="liveopen"]');
  assert.deepEqual(rows.map((b) => b.dataset.v), ["t1", "t2"]);
  assert.match(rows[0].querySelector(".mono img.remote").getAttribute("src"), /domain=zebrawidgets\.example/);
  assert.equal(rows[1].querySelector(".mono img"), null, "no domain: initials only");
  assert.match(rows[0].textContent, /rules fit/, "the fit summary is shown");
});

test("the Popping up now row shows the server's step in the usual words, with logos and no age", async () => {
  const row = $("section.bubbles");
  assert.equal(row.querySelector("h2 span").textContent, "· last 7 days · United States");
  assert.equal(row.querySelector(".bubble-note").textContent, "None in Washington yet, so showing the United States.");
  const ids = [...new Set($$('section.bubbles .bubble[data-a="liveopen"]').map((b) => b.dataset.v))];
  assert.deepEqual(ids, ["p1", "p2"]);
  assert.match(row.querySelector('.bubble[data-v="p1"] .mono img.remote').getAttribute("src"), /domain=yaklabs\.example/);
  for (const b of row.querySelectorAll(".bubble")) assert.doesNotMatch(b.textContent, /\bago\b|\b(minute|hour|day)s?\b|\btoday\b/i);
  assert.equal(row.querySelector(".bubble-age"), null);
});

test("opening a posting from Today shows it without loading the whole list", async () => {
  $('.bubble[data-v="p1"]').click(); await tick(); await tick();
  assert.equal(location.hash, "#/live/p1");
  assert.match($("h1").textContent, /Product Designer/);
  assert.deepEqual(listReads(), []);
  location.hash = "#/today"; await tick(); await tick();
});

test("hiding a job asks again with it hidden", async () => {
  const before = calls.filter((c) => c.path === "/api/jobs/today").length;
  $('.todo [data-a="livehide"][data-v="t1"]').click(); await tick(); await tick();
  const asks = calls.filter((c) => c.path === "/api/jobs/today");
  assert.ok(asks.length > before);
  assert.deepEqual(JSON.parse(asks.at(-1).body).hidden.sort(), ["gone", "t1"]);
  assert.ok(!$$('.todo button[data-a="liveopen"]').some((b) => b.dataset.v === "t1"));
  assert.deepEqual(listReads(), []);
});
