// A failing POST /api/jobs/today (a 500, not a 404) does not fall back to downloading the whole list: Today says it
// could not load, and GET /api/jobs is never asked for.
// Run with: node --test tools/today-endpoint-error.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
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

const calls = [];
globalThis.fetch = window.fetch = async (path, init = {}) => {
  calls.push({ method: init.method || "GET", path: String(path) });
  const reply = (status, body) => ({ ok: status < 300, status, json: async () => body });
  if (path === "/api/jobs/today") return reply(500, { error: "internal_error" });
  if (path === "/api/me") return reply(200, { csrf: "tok" });
  return reply(200, { jobs: [], failedSources: [], fetchedAt: null, boardCount: 1 });
};
const tick = () => new Promise((r) => setTimeout(r, 20));

test("a 500 shows the error and does not load the whole list", async () => {
  await import("../seekfolio-site/app.js");
  location.hash = "#/today"; for (let i = 0; i < 5; i++) await tick();
  assert.ok(calls.some((c) => c.path === "/api/jobs/today"));
  assert.equal(calls.filter((c) => c.method === "GET" && c.path === "/api/jobs").length, 0);
  assert.match(document.body.textContent, /Couldn’t load live jobs/);
});
