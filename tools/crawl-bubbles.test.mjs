// The Today bubble row (demand-crawl Task 9). Unit tests drive createCrawlRow with fake timers, a fake animation
// frame and a scripted status endpoint. The Today page uses the sliding row again (bubbles.js), so the last test
// loads the real app.js and checks that row is what renders and this module is not mounted there.
// Run with: node --test tools/crawl-bubbles.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, settle } from "./account-harness.mjs";

openApp({});
server.handle = standardServer({ "GET /api/me": json(200, { id: "u1", email: "zed@example.com", alertFrequency: "OFF", csrf: "t" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }) });
const { createCrawlRow, STAGE_HEIGHT, POLL_MS } = await import("../seekfolio-site/crawl-bubbles.js");
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const JOBS = [{ id: "a1", company: "Figma", title: "Designer", logoDomain: "figma.com" }, { id: "a2", company: "Stripe", title: "Engineer", logoDomain: "" }];

// A row wired to fakes: `ticks` holds scheduled timers, `frames` pending animation frames.
function setup({ reduced = false, replies = [], width = 600 } = {}) {
  const ticks = [], frames = [], asked = [];
  let clock = 1e6;
  const api = { get: async (path) => { asked.push(path); const r = replies.shift(); if (r instanceof Error) throw r; return r; } };
  const row = createCrawlRow({ api, esc, reduced: () => reduced, now: () => clock,
    raf: (f) => frames.push(f), caf: () => { frames.length = 0; },
    setT: (f, ms) => { ticks.push({ f, ms }); return ticks.length; }, clearT: () => { ticks.length = 0; } });
  const host = document.createElement("div");
  document.body.append(host);
  const show = (items = JOBS) => {
    host.innerHTML = row.html(items, { span: "last 24 hours", ready: true });
    Object.defineProperty(host.querySelector("[data-crawl-stage]"), "clientWidth", { value: width, configurable: true });
    return host.querySelector("[data-crawlrow]");
  };
  const next = async () => { await new Promise((r) => setTimeout(r, 0)); };
  const frame = (t) => { const f = frames.pop(); f?.(t); };
  return { row, host, show, ticks, frames, asked, next, frame };
}

test("the row is a labelled stage of logo bubbles with the old row's heading and a fixed height", () => {
  const t = setup(); const root = t.show();
  const stage = root.querySelector("[data-crawl-stage]");
  assert.equal(stage.style.height, `${STAGE_HEIGHT}px`);
  assert.equal(stage.getAttribute("role"), "img");
  assert.equal(stage.getAttribute("aria-label"), "2 recent jobs matching your titles");
  assert.equal(stage.querySelectorAll(".crawl-bubble").length, 2);
  assert.match(root.querySelector("h2").textContent, /Popping up now/);
  assert.ok(stage.querySelector("img"));
});

test("company text is escaped", () => {
  const t = setup(); const root = t.show([{ id: "x", company: "<img src=x onerror=alert(1)>", title: "\"><b>t</b>", logoDomain: "" }]);
  assert.equal(root.querySelectorAll("img, b").length, 0);
  assert.equal(root.querySelector(".initials").textContent, "<I");
});

test("reduced motion: static row, no frames, same height, and status is still read", async () => {
  const t = setup({ reduced: true, replies: [{ status: "NONE" }] });
  const root = t.show(); t.row.mount(root, { poll: true }); await t.next();
  assert.equal(t.frames.length, 0);
  assert.ok(!root.querySelector(".crawl-stage").classList.contains("live"));
  assert.equal(root.querySelector(".crawl-stage").style.height, `${STAGE_HEIGHT}px`);
  assert.equal(root.querySelectorAll(".crawl-bubble").length, 2);
});

test("with motion: bubbles rise one by one and the height never changes", () => {
  const t = setup(); const root = t.show(); const stage = root.querySelector("[data-crawl-stage]");
  t.row.mount(root);
  assert.ok(stage.classList.contains("live"));
  assert.equal(stage.querySelectorAll(".crawl-bubble").length, 0, "queued, not yet admitted");
  assert.equal(t.frames.length, 1);
  t.frame(0); t.frame(16); t.frame(200);
  assert.equal(stage.querySelectorAll(".crawl-bubble").length, 2);
  assert.match(stage.querySelector(".crawl-bubble").style.transform, /translate\(/);
  assert.equal(stage.style.height, `${STAGE_HEIGHT}px`);
});

test("polls every 4 s while QUEUED or RUNNING, adds a bubble per finished board, stops at DONE", async () => {
  const t = setup({ reduced: true, replies: [
    { status: "QUEUED", boards: [] },
    { status: "RUNNING", boards: [{ company: "Acme", logoDomain: "acme.com", jobsFound: 3 }] },
    { status: "RUNNING", boards: [{ company: "Acme", logoDomain: "acme.com" }, { company: "Globex", logoDomain: "" }] },
    { status: "DONE", boards: [{ company: "Acme" }, { company: "Globex" }, { company: "Initech" }] },
    { status: "DONE", boards: [{ company: "Never" }] }] });
  const root = t.show(); const stage = root.querySelector("[data-crawl-stage]");
  t.row.mount(root, { poll: true }); await t.next();
  assert.equal(root.querySelector("[data-crawl-caption]").textContent, "Finding jobs for you");
  assert.equal(t.ticks.at(-1).ms, POLL_MS);
  assert.equal(stage.querySelectorAll(".crawl-bubble").length, 2);
  const counts = [];
  for (let i = 0; i < 3; i++) { t.ticks.pop().f(); await t.next(); counts.push(stage.querySelectorAll(".crawl-bubble").length); }
  assert.deepEqual(counts, [3, 4, 5]);
  assert.equal(stage.getAttribute("aria-label"), "5 recent jobs matching your titles");
  assert.equal(t.ticks.length, 0, "no timer after DONE");
  assert.equal(root.querySelector("[data-crawl-caption]").textContent, "");
  assert.equal(t.asked.length, 4);
  assert.ok(t.asked.every((p) => p === "/api/me/crawl-status"));
});

test("a redraw right after a finished check does not ask again", async () => {
  const t = setup({ reduced: true, replies: [{ status: "DONE", boards: [] }, { status: "DONE", boards: [] }] });
  t.row.mount(t.show(), { poll: true }); await t.next();
  t.row.mount(t.show(), { poll: true }); await t.next();
  assert.equal(t.asked.length, 1);
});

test("FAILED and NONE stop polling; leaving the page cancels the timer", async () => {
  for (const status of ["FAILED", "NONE"]) {
    const t = setup({ reduced: true, replies: [{ status }] });
    t.row.mount(t.show(), { poll: true }); await t.next();
    assert.equal(t.ticks.length, 0, status);
  }
  const t = setup({ reduced: true, replies: [{ status: "RUNNING", boards: [] }] });
  t.row.mount(t.show(), { poll: true }); await t.next();
  assert.equal(t.ticks.length, 1);
  t.row.mount(null);
  assert.equal(t.ticks.length, 0);
});

test("never polls without poll:true (dev user, signed out), and gives up after repeated errors", async () => {
  const t = setup({ replies: [{ status: "RUNNING" }] });
  t.row.mount(t.show(), { poll: false }); await t.next();
  assert.equal(t.asked.length, 0);
  const e = setup({ reduced: true, replies: [new Error("500"), new Error("500"), new Error("500"), { status: "RUNNING" }] });
  e.row.mount(e.show(), { poll: true }); await e.next();
  for (let i = 0; i < 2; i++) { e.ticks.pop().f(); await e.next(); }
  assert.equal(e.ticks.length, 0);
  assert.equal(e.asked.length, 3);
});

test("with no jobs the empty message sits inside the same fixed-height stage", () => {
  const t = setup(); const root = t.show([]);
  assert.match(root.querySelector(".bubble-none").textContent, /^No postings in the last 7 days\. See all jobs$/);
  assert.equal(root.querySelector("[data-crawl-stage]").style.height, `${STAGE_HEIGHT}px`);
});

test("a wider step shows its note, and the label does not claim your titles when they were dropped", () => {
  const t = setup(), host = document.createElement("div");
  document.body.append(host);
  host.innerHTML = t.row.html([{ id: "a", company: "Acme", title: "Engineer" }], { span: "last 7 days · all new jobs", ready: true, note: "Nothing new for your job titles, so showing all new postings.", titles: false });
  assert.equal(host.querySelector(".bubble-note").textContent, "Nothing new for your job titles, so showing all new postings.");
  assert.equal(host.querySelector("[data-crawl-stage]").getAttribute("aria-label"), "1 recent job");
  host.innerHTML = t.row.html([{ id: "a", company: "Acme", title: "Designer" }], { span: "last 24 hours", ready: true });
  assert.equal(host.querySelector(".bubble-note"), null);
  assert.equal(host.querySelector("[data-crawl-stage]").getAttribute("aria-label"), "1 recent job matching your titles");
});

test("Today (real app.js): the old sliding row is back and this module is not mounted", async () => {
  document.body.querySelectorAll("body > div:not(#app)").forEach((d) => d.remove()); // the unit tests' hosts
  await import("../seekfolio-site/app.js");
  location.hash = "#/today"; await settle();
  assert.equal($$("[data-crawlrow], [data-crawl-stage], .crawl-bubble").length, 0);
  assert.equal($$("section.bubbles").length, 1);
  assert.ok($("main.page .wrap").contains($("section.bubbles")));
});
