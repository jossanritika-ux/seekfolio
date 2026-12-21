// Unit tests for the new `pay()` formatting in seekfolio-site/live.js (Task 11, R1-R4 of
// task-11-carried.md). Run with: node --test tools/pay-format.test.mjs
// (needs `npm ci --ignore-scripts` in tools/ first, for jsdom).
//
// live.js imports bubbles.js, which touches browser globals (matchMedia, document,
// requestAnimationFrame) at import time, so those are shimmed first — same approach as
// the retired tools/capture-goldens.mjs.
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const { window } = new JSDOM("<!doctype html><html><body></body></html>");
globalThis.document = window.document;
globalThis.DOMParser = window.DOMParser;
globalThis.matchMedia = () => ({ matches: true });
globalThis.requestAnimationFrame = () => 0;

const { pay, createLive } = await import("../seekfolio-site/live.js");

test("pay(): legacy salary (no pay field) — byte-identical to today's formatting", () => {
  assert.equal(pay({ salary: { min: 120000, max: 150000 } }), "$120k–$150k");
  assert.equal(pay({ salary: { min: 90000, max: 90000 } }), "$90k–$90k");
});

test("pay(): no salary and no pay — not stated", () => {
  assert.equal(pay({}), "Salary not stated");
  assert.equal(pay({ salary: null, pay: null }), "Salary not stated");
});

test("pay(): pay takes priority over a legacy salary when both are present", () => {
  assert.equal(pay({ salary: { min: 1, max: 2 }, pay: { min: 45, max: 60, currency: "USD", period: "HOUR" } }), "$45–$60/hr");
});

test("pay(): HOUR — raw amount, 2 decimals only when fractional", () => {
  assert.equal(pay({ pay: { min: 45, max: 60, currency: "USD", period: "HOUR" } }), "$45–$60/hr");
  assert.equal(pay({ pay: { min: 22.5, max: 28.5, currency: "USD", period: "HOUR" } }), "$22.50–$28.50/hr");
});

test("pay(): DAY and WEEK get their own suffix", () => {
  assert.equal(pay({ pay: { min: 400, max: 500, currency: "USD", period: "DAY" } }), "$400–$500/day");
  assert.equal(pay({ pay: { min: 2000, max: 2500, currency: "USD", period: "WEEK" } }), "$2,000–$2,500/wk");
});

test("pay(): MONTH/YEAR/UNSPECIFIED (non-INR) — divided by 1000, rounded, k suffix", () => {
  assert.equal(pay({ pay: { min: 12000, max: 15000, currency: "USD", period: "MONTH" } }), "$12k–$15k/mo");
  assert.equal(pay({ pay: { min: 90000, max: 110000, currency: "GBP", period: "YEAR" } }), "£90k–£110k");
  assert.equal(pay({ pay: { min: 150000, max: 180000, currency: "USD", period: "UNSPECIFIED" } }), "$150k–$180k");
});

test("pay(): YEAR has no suffix, UNSPECIFIED has no suffix (no guessed period)", () => {
  assert.equal(pay({ pay: { min: 100000, max: 120000, currency: "USD", period: "YEAR" } }), "$100k–$120k");
  assert.equal(pay({ pay: { min: 100000, max: 120000, currency: "USD", period: "UNSPECIFIED" } }), "$100k–$120k");
});

test("pay(): an unknown currency falls back to '<CODE> ' prefix", () => {
  assert.equal(pay({ pay: { min: 120000, max: 150000, currency: "CHF", period: "YEAR" } }), "CHF 120k–CHF 150k");
});

test("pay(): a rounded-to-0 k amount falls back to raw formatting instead of showing $0k", () => {
  assert.equal(pay({ pay: { min: 200, max: 400, currency: "USD", period: "UNSPECIFIED" } }), "$200–$400");
});

test("pay(): INR YEAR under 1 crore uses LPA (lakhs)", () => {
  assert.equal(pay({ pay: { min: 1800000, max: 2500000, currency: "INR", period: "YEAR" } }), "₹18–25 LPA");
});

test("pay(): INR UNSPECIFIED under 1 crore uses L, no space, no 'per annum' implied", () => {
  assert.equal(pay({ pay: { min: 1800000, max: 2500000, currency: "INR", period: "UNSPECIFIED" } }), "₹18–25L");
});

test("pay(): INR YEAR at or above 1 crore uses Cr, 1-2 significant decimals, trailing .0 dropped", () => {
  assert.equal(pay({ pay: { min: 12000000, max: 15000000, currency: "INR", period: "YEAR" } }), "₹1.2–1.5 Cr");
});

test("pay(): INR UNSPECIFIED at or above 1 crore uses Cr with no space", () => {
  assert.equal(pay({ pay: { min: 12000000, max: 15000000, currency: "INR", period: "UNSPECIFIED" } }), "₹1.2–1.5Cr");
});

test("pay(): the unit for INR lakh/crore is picked from the larger amount (max), applied to both", () => {
  // min alone (80 lakh) would round to lakhs, but max (1.2 crore) picks crore for both.
  assert.equal(pay({ pay: { min: 8000000, max: 12000000, currency: "INR", period: "YEAR" } }), "₹0.8–1.2 Cr");
});

test("pay(): INR MONTH/WEEK/DAY/HOUR use the generic raw-rupee rules, no lakh/crore scaling", () => {
  assert.equal(pay({ pay: { min: 50000, max: 70000, currency: "INR", period: "MONTH" } }), "₹50,000–70,000/mo");
});

test("pay(): INR lakh value with a fractional lakh shows 1 decimal", () => {
  assert.equal(pay({ pay: { min: 1850000, max: 2500000, currency: "INR", period: "YEAR" } }), "₹18.5–25 LPA");
});

// R4 (task-11-carried.md): fetchedAt: null, before the first crawl has ever run, must not throw
// on `new Date(null)` (the epoch) — load() must guard it rather than assume a real timestamp.
test("load(): fetchedAt null (no crawl yet) does not throw and is not treated as the epoch", async () => {
  globalThis.fetch = async () => ({ ok: true, json: async () => ({ fetchedAt: null, failedSources: [], jobs: [] }) });
  const h = { render() {}, S: () => ({ titles: {}, jobState: {} }), visaOn: () => false };
  const live = createLive(h);
  live.actions.livereload();
  for (let i = 0; i < 50 && live.loadState() !== "error" && live.loadState() !== "ready"; i++) {
    await new Promise((r) => setTimeout(r, 0));
  }
  assert.equal(live.loadState(), "error"); // no jobs yet: same "couldn't load" state as today, not a crash
  assert.equal(live.top(5).at, undefined); // no real fetchedAt — never the epoch's local time
});

// Also from R4: a network failure on GET /api/jobs (the whole call, not a per-source failure like
// before) must land in the existing "error" state, not an unhandled rejection that leaves the UI
// stuck on "Loading…" forever.
test("load(): a failed /api/jobs request lands in the existing error state", async () => {
  globalThis.fetch = async () => { throw new TypeError("network error"); };
  const h = { render() {}, S: () => ({ titles: {}, jobState: {} }), visaOn: () => false };
  const live = createLive(h);
  live.actions.livereload();
  for (let i = 0; i < 50 && live.loadState() !== "error" && live.loadState() !== "ready"; i++) {
    await new Promise((r) => setTimeout(r, 0));
  }
  assert.equal(live.loadState(), "error");
});
