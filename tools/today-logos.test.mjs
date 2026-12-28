// The Today page's "Top matches" list shows each live company's logo from the API's logoDomain, not only for the few
// companies in logos.js's built-in table. Loads the real app.js in jsdom.
// Run with: node --test tools/today-logos.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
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

localStorage.setItem("seekfolio-prototype-v2", JSON.stringify({ country: "US" }));
const posted = new Date(Date.now() - 3 * 36e5).toISOString();
const US = [{ country: "US", region: "Washington", city: "Seattle" }];
const JOBS = [
  { id: "gl1", title: "Product Designer", company: "Zebra Widgets", logoDomain: "zebrawidgets.example", location: "Seattle", posted, text: "", url: "https://example.com/gl1", country: "US", countries: ["US"], places: US },
  { id: "nd1", title: "Product Designer", company: "Nodomain Co", location: "Seattle", posted, text: "", url: "https://example.com/nd1", country: "US", countries: ["US"], places: US },
];
globalThis.fetch = async () => ({ ok: true, status: 200, json: async () => ({ jobs: JOBS, failedSources: [], fetchedAt: null, boardCount: 2 }) });
window.fetch = globalThis.fetch;

await import("../seekfolio-site/app.js");
const tick = () => new Promise((r) => setTimeout(r, 20));

test("Top matches use the API's logo domain for a company outside the built-in table", async () => {
  location.hash = "#/jobs"; await tick(); await tick();
  document.querySelector('[data-a="livereload"]')?.click(); await tick(); await tick();
  location.hash = "#/today"; await tick(); await tick();
  const rows = [...document.querySelectorAll('.todo button[data-a="liveopen"]')];
  const row = (id) => rows.find((b) => b.dataset.v === id);
  assert.ok(row("gl1"), "the job is listed in Top matches");
  const img = row("gl1").querySelector(".mono img.remote");
  assert.ok(img, "a logo image is shown");
  assert.match(img.getAttribute("src"), /domain=zebrawidgets\.example/);
  assert.equal(row("nd1")?.querySelector(".mono img"), null, "no domain: initials only");
});
