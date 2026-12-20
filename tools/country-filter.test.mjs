// Tests for the Country filter and the API logoDomain (Task 19).
// Run with: node --test tools/country-filter.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
//
// Part 1 tests the pure helpers in seekfolio-site/job-fields.js and logoImg().
// Part 2 loads the real app.js in jsdom and drives the Country dropdown with the keyboard.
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

const JOBS = [
  { id: "de1", title: "Product Designer", company: "Figma", location: "Berlin", country: "DE", posted: "2026-12-19", text: "design", url: "https://example.com/1" },
  { id: "us1", title: "Product Designer", company: "Stripe", location: "New York", country: "US", posted: "2026-12-19", text: "design", url: "https://example.com/2" },
  { id: "us2", title: "Product Designer", company: "Ramp", location: "Remote", country: "us", posted: "2026-12-19", text: "design", url: "https://example.com/3" },
  { id: "mc1", title: "Product Designer", company: "Expedia", location: "Chicago; Seattle; Berlin", country: null, countries: ["DE", "US"], posted: "2026-12-19", text: "design", url: "https://example.com/6" },
  { id: "xx1", title: "Product Designer", company: "Notion", location: "Somewhere", country: null, posted: "2026-12-19", text: "design", url: "https://example.com/4" },
  { id: "xx2", title: "Product Designer", company: "Linear", location: "Elsewhere", posted: "2026-12-19", text: "design", url: "https://example.com/5" },
];
globalThis.fetch = async () => ({ ok: true, status: 200, json: async () => ({ jobs: JOBS, failedSources: [], fetchedAt: null }) });
window.fetch = globalThis.fetch;

const { countryName, countryOptions, countryOk, filterCountries, plainHostname } = await import("../seekfolio-site/job-fields.js");
const { logoImg } = await import("../seekfolio-site/logos.js");

test("countryName: English region names, unknown codes pass through", () => {
  assert.equal(countryName("DE"), "Germany");
  assert.equal(countryName("us"), "United States");
  assert.equal(countryName(""), "");
  assert.equal(countryName(null), "");
  assert.equal(countryName("ZZ"), "ZZ");
});

test("countryOptions: distinct, sorted by name, jobs without a country add nothing", () => {
  const opts = countryOptions([...JOBS, { country: "IN" }, { country: "AU" }]);
  assert.deepEqual(opts.map((o) => o.name), ["Australia", "Germany", "India", "United States"]);
  assert.deepEqual(opts.map((o) => o.code), ["AU", "DE", "IN", "US"]);
  assert.deepEqual(countryOptions([{ country: null }, {}]), []);
});

test("countryOptions: a job in several countries adds each of them", () => {
  const opts = countryOptions([{ country: null, countries: ["US", "CA", "in"] }, { country: "DE" }]);
  assert.deepEqual(opts.map((o) => o.code), ["CA", "DE", "IN", "US"]);
});

test("countryOk: no selection shows all; a selection shows only jobs in that country", () => {
  assert.equal(countryOk({ country: "DE" }, ""), true);
  assert.equal(countryOk({ country: "DE" }, undefined), true);
  assert.equal(countryOk({ country: "DE" }, "DE"), true);
  assert.equal(countryOk({ country: "de" }, "DE"), true);
  assert.equal(countryOk({ country: "US" }, "DE"), false);
  assert.equal(countryOk({ country: null }, "DE"), false);
  assert.equal(countryOk({}, "DE"), false);
  assert.equal(countryOk({ country: null, countries: [] }, "DE"), false);
  assert.equal(countryOk({ country: null }, ""), true);
  assert.equal(countryOk({ country: null, countries: ["US", "CA"] }, "CA"), true);
  assert.equal(countryOk({ country: null, countries: ["US", "CA"] }, "IN"), false);
  assert.equal(countryOk({ country: "DE", countries: ["US"] }, "DE"), false, "countries wins when present");
});

test("filterCountries: case-insensitive name match, exact code match, empty query keeps all", () => {
  const all = [{ code: "", name: "All countries" }, { code: "DE", name: "Germany" }, { code: "US", name: "United States" }];
  assert.equal(filterCountries(all, "").length, 3);
  assert.deepEqual(filterCountries(all, "GERM").map((o) => o.code), ["DE"]);
  assert.deepEqual(filterCountries(all, "united").map((o) => o.code), ["US"]);
  assert.deepEqual(filterCountries(all, "us").map((o) => o.code), ["US"]);
  assert.deepEqual(filterCountries(all, "zzz"), []);
});

test("plainHostname: accepts hostnames only", () => {
  assert.equal(plainHostname("Figma.com"), "figma.com");
  assert.equal(plainHostname("careers.linear.app"), "careers.linear.app");
  for (const bad of ["", null, undefined, 5, "https://evil.com", "evil.com/x", "evil.com:8080", "a b.com", "x.com&sz=1", 'x.com"onerror=1', "localhost", "-a.com", "a.com?x", "evil.com#"]) {
    assert.equal(plainHostname(bad), "", String(bad));
  }
});

test("logoImg: API logoDomain wins, DOMAINS is the fallback, a job without the field still works", () => {
  assert.match(logoImg("Unlisted Co", "unlisted.example"), /domain=unlisted\.example&/);
  assert.match(logoImg("Figma", "other.com"), /domain=other\.com&/);
  assert.match(logoImg("Figma"), /domain=figma\.com&/);
  assert.match(logoImg("Figma", null), /domain=figma\.com&/);
  assert.equal(logoImg("Unlisted Co"), "");
  assert.equal(logoImg("Unlisted Co", "https://evil.com/x"), "");
  assert.match(logoImg("Figma", 'x.com"><script>'), /domain=figma\.com&/);
  assert.doesNotMatch(logoImg("Tidepool Labs", "evil.com"), /evil/);
});

// ---- Part 2: the real app ----
await import("../seekfolio-site/app.js");
const $ = (s) => document.querySelector(s);
const tick = () => new Promise((r) => setTimeout(r, 20));
const key = (el, k) => el.dispatchEvent(new window.KeyboardEvent("keydown", { key: k, bubbles: true, cancelable: true }));
const type = (el, v) => { el.value = v; el.dispatchEvent(new window.Event("input", { bubbles: true })); };
const jobIds = () => [...document.querySelectorAll('[data-a="liveopen"][data-v]')].map((e) => e.dataset.v).filter((v, i, a) => a.indexOf(v) === i);

test("Country dropdown: sits after Location, opens as a searchable combobox, filters by typing, picks with Enter", async () => {
  location.hash = "#/profile/fit";
  await tick(); await tick();
  const labels = [...document.querySelectorAll(".field-label")].map((l) => l.textContent);
  assert.ok(labels.indexOf("Country") === labels.indexOf("Location") + 1, labels.join());
  const btn = $('[data-a="ddtoggle"][data-v="country"]');
  assert.equal(btn.className, $('[data-a="ddtoggle"][data-v="level"]').className, "same control look as Level");
  assert.equal(btn.textContent, "All countries");

  btn.click(); await tick();
  const box = $('[role="combobox"]');
  assert.equal(box.getAttribute("aria-expanded"), "true");
  assert.equal(document.activeElement, box);
  let opts = [...document.querySelectorAll("#dd-country [role=option]")].map((o) => o.textContent);
  assert.deepEqual(opts, ["All countries", "Germany", "United States"]);

  type(box, "ger"); await tick();
  opts = [...document.querySelectorAll("#dd-country [role=option]")].map((o) => o.textContent);
  assert.deepEqual(opts, ["Germany"]);
  assert.equal($('[role="combobox"]').getAttribute("aria-activedescendant"), "dd-country-0");
  type($('[role="combobox"]'), "zzz"); await tick();
  assert.match($("#dd-country").textContent, /No matching country/);

  type($('[role="combobox"]'), ""); await tick();
  key($('[role="combobox"]'), "ArrowDown"); await tick();
  assert.equal($('.dd-opt[data-active="true"]').textContent, "Germany");
  key($('[role="combobox"]'), "Enter"); await tick();
  assert.equal($('[data-a="ddtoggle"][data-v="country"]').textContent, "Germany");
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).country, "DE");
});

test("Country dropdown: Escape closes without changing the choice", async () => {
  $('[data-a="ddtoggle"][data-v="country"]').click(); await tick();
  key($('[role="combobox"]'), "Escape"); await tick();
  assert.equal($('[role="combobox"]'), null);
  assert.equal($('[data-a="ddtoggle"][data-v="country"]').textContent, "Germany");
});

test("Jobs list: a country shows only that country; All countries shows everything, including jobs with none", async () => {
  location.hash = "#/jobs"; await tick(); await tick();
  assert.deepEqual(jobIds().sort(), ["de1", "mc1"]);
  location.hash = "#/profile/fit"; await tick();
  $('[data-a="ddtoggle"][data-v="country"]').click(); await tick();
  type($('[role="combobox"]'), "united"); await tick();
  key($('[role="combobox"]'), "Enter"); await tick();
  location.hash = "#/jobs"; await tick();
  assert.deepEqual(jobIds().sort(), ["mc1", "us1", "us2"]);
  location.hash = "#/profile/fit"; await tick();
  $('[data-a="ddtoggle"][data-v="country"]').click(); await tick();
  key($('[role="combobox"]'), "ArrowUp"); await tick(); // wraps from the first option to the last
  assert.equal($('.dd-opt[data-active="true"]').textContent, "United States");
  type($('[role="combobox"]'), "all"); await tick();
  key($('[role="combobox"]'), "Enter"); await tick();
  location.hash = "#/jobs"; await tick();
  assert.deepEqual(jobIds().sort(), ["de1", "mc1", "us1", "us2", "xx1", "xx2"]);
});
