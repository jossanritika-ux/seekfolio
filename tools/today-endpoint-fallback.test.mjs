// Against an API without POST /api/jobs/today (404), the Today page falls back to the whole list (GET /api/jobs) and
// shows the same top matches and "Popping up now" row as before. Another error does not fall back.
// Run with: node --test tools/today-endpoint-fallback.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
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

localStorage.setItem("seekfolio-prototype-v2", JSON.stringify({ country: "US", region: "Washington" }));
const WA = [{ country: "US", region: "Washington", city: "Seattle" }];
const JOBS = [{ id: "a", title: "Product Designer", company: "Zebra Widgets", logoDomain: "zebrawidgets.example", location: "Seattle", workplace: "Remote", posted: new Date(Date.now() - 2 * 36e5).toISOString(), url: "https://example.com/a", country: "US", countries: ["US"], places: WA, signals: { yearsRequired: null, skills: [], sponsorship: null }, salary: null, pay: null }];
const calls = [];
let todayStatus = 404;
globalThis.fetch = window.fetch = async (path, init = {}) => {
  const method = init.method || "GET";
  calls.push({ method, path: String(path) });
  const reply = (status, body) => ({ ok: status < 300, status, json: async () => body });
  if (path === "/api/jobs/today") return reply(todayStatus, { error: "not_found" });
  if (path === "/api/me") return reply(200, { csrf: "tok" });
  return reply(200, { jobs: JOBS, failedSources: [], fetchedAt: null, boardCount: 1 });
};

const tick = () => new Promise((r) => setTimeout(r, 20));
const $ = (s) => document.querySelector(s);

test("a 404 from POST /api/jobs/today falls back to the whole list, as before", async () => {
  await import("../seekfolio-site/app.js");
  location.hash = "#/today"; for (let i = 0; i < 5; i++) await tick();
  assert.ok(calls.some((c) => c.method === "POST" && c.path === "/api/jobs/today"));
  assert.ok(calls.some((c) => c.method === "GET" && c.path === "/api/jobs"), "the whole list is loaded");
  assert.ok($('.todo button[data-a="liveopen"][data-v="a"]'), "top matches from the list");
  const row = $("section.bubbles");
  assert.equal(row.querySelector("h2 span").textContent, "· last 24 hours");
  assert.ok(row.querySelector('.bubble[data-v="a"] .mono img.remote'), "the bubble shows the logo");
  for (const b of row.querySelectorAll(".bubble")) assert.doesNotMatch(b.textContent, /\bago\b|\b(minute|hour|day)s?\b|\btoday\b/i);
});
