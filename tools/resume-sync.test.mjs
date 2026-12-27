// Resume and profile storage (resume-storage): the debounced writers in sync.js on their own (fake timers, fake api),
// then the real app.js in jsdom for a signed-in user whose profile and resume are on the server: the page shows them,
// nothing is pushed on load, the saved browser copy never holds the resume lines, Delete removes it, and signing out
// clears the onboarding data but keeps the rest. Run with: node --test tools/resume-sync.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { createSync, profilePayload, resumePayload, applySaved, mergeFound } from "../seekfolio-site/sync.js";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent } from "./account-harness.mjs";

const DEV = "dev@seekfolio.local";
const PROFILE = { name: "Ann Lee", title: "Designer", skills: ["Figma", "Research"], years: 7, email: "ann@example.com", site: "ann.design", location: "Berlin" };
const RESUME = { lines: ["Ann Lee", "Designer at Acme", "Led the design system"], fileName: "ann.pdf", updatedAt: "2026-12-27T10:00:00Z" };
const STATE = { profile: PROFILE, resume: RESUME, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] };

function fakes({ email = "ann@example.com", state = STATE, status = 0 } = {}) {
  const puts = [], timers = [];
  let gets = 0;
  const api = {
    get: async (path) => { if (path === "/api/me/state") { gets++; return state; } throw new Error(path); },
    send: async (method, path, body) => { puts.push({ method, path, body }); if (status) { const e = new Error(String(status)); e.status = status; throw e; } return body; },
  };
  const session = { load: async () => (email ? { id: "u", email, csrf: "t" } : null) };
  const t = { set: (f, ms) => { const h = { f, ms, live: true }; timers.push(h); return h; }, clear: (h) => { h.live = false; } };
  const fire = async () => { for (const h of timers.filter((x) => x.live)) { h.live = false; await h.f(); } };
  return { api, session, timers: t, puts, fire, all: timers, gets: () => gets };
}
const page = (extra = {}) => ({ onb: { file: "ann.pdf", resumeLines: ["a", "", " b "], profile: { name: "Ann", title: "", loc: "Berlin", years: "5 years", site: "", email: "a@b.c" }, skills: ["Figma", ""] }, ...extra });

test("saved() shows what the server holds from the one state request", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  assert.deepEqual(sync.saved(), { profile: PROFILE, resume: RESUME });
  assert.equal(f.gets(), 1);
});

test("saved() is empty for a new account, the dev user and a signed-out page", async () => {
  for (const [email, state] of [["ann@example.com", { profile: null, resume: null, fitRules: null }], [DEV, STATE], [null, STATE]]) {
    const sync = createSync({ ...fakes({ email, state }), devEmail: DEV });
    await sync.init();
    assert.deepEqual(sync.saved(), { profile: null, resume: null });
  }
});

test("pushProfile waits a second, sends once, maps loc to location and drops empty values", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushProfile(page()); sync.pushProfile(page());
  assert.equal(f.puts.length, 0);
  assert.deepEqual(f.all.filter((h) => h.live).map((h) => h.ms), [1000]);
  await f.fire();
  assert.deepEqual(f.puts, [{ method: "PUT", path: "/api/me/state/profile", body: { name: "Ann", location: "Berlin", years: "5 years", email: "a@b.c", skills: ["Figma"] } }]);
});

test("pushResume sends only the text lines and the file name, no blanks", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushResume(page()); await f.fire();
  assert.deepEqual(f.puts, [{ method: "PUT", path: "/api/me/state/resume", body: { lines: ["a", "b"], fileName: "ann.pdf" } }]);
});

test("nothing is sent for a resume with no lines", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushResume({ onb: { file: "x.pdf", resumeLines: null } }); await f.fire();
  assert.equal(f.puts.length, 0);
});

test("deleteResume sends DELETE at once, not after the pause, and replaces a pending resume push", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushResume({ onb: { file: "x.pdf", resumeLines: ["a"] } });
  sync.deleteResume(); await Promise.resolve(); await Promise.resolve();
  assert.deepEqual(f.puts, [{ method: "DELETE", path: "/api/me/state/resume", body: undefined }]);
  await f.fire();
  assert.equal(f.puts.length, 1, "the earlier pending resume push was cancelled, not sent after the delete");
});

test("the dev user, a signed-out page and an unreadable state push nothing", async () => {
  const unreadable = { get: async () => { throw Object.assign(new Error("500"), { status: 500 }); } };
  for (const f of [fakes({ email: DEV }), fakes({ email: null }), { ...fakes(), api: { ...fakes().api, ...unreadable } }]) {
    const sent_ = f.puts; const sync = createSync({ ...f, devEmail: DEV });
    await sync.init();
    sync.pushProfile(page()); sync.pushResume(page()); sync.deleteResume();
    await f.fire();
    assert.equal(sent_.length, 0);
  }
});

test("a refused (4xx) write is not retried; a server error is tried MAX_TRIES times", async () => {
  const refused = fakes({ status: 400 }); const a = createSync({ ...refused, devEmail: DEV });
  await a.init(); a.pushResume(page());
  for (let i = 0; i < 6; i++) await refused.fire();
  assert.equal(refused.puts.length, 1);
  const down = fakes({ status: 503 }); const b = createSync({ ...down, devEmail: DEV });
  await b.init(); b.pushProfile(page());
  for (let i = 0; i < 6; i++) await down.fire();
  assert.equal(down.puts.length, 3);
});

test("payload limits: 400 lines of at most 2000 characters, 100-character file name, no NUL, under 60 KB", () => {
  const many = { onb: { file: "f".repeat(150), resumeLines: Array.from({ length: 500 }, (_, i) => `line ${i}\u0000`) } };
  const p = resumePayload(many);
  assert.equal(p.lines.length, 400); assert.equal(p.fileName.length, 100); assert.ok(!p.lines[0].includes("\u0000"));
  const big = resumePayload({ onb: { file: "x.pdf", resumeLines: Array.from({ length: 400 }, () => "x".repeat(2000)) } });
  assert.ok(new TextEncoder().encode(JSON.stringify(big)).length < 64 * 1024);
  assert.deepEqual(profilePayload({ onb: { profile: { years: 3 }, skills: [] } }), { years: 3 });
});

test("applySaved fills the page from the server and clears a stale file when the server has no resume", () => {
  const S = { onb: { file: "old.pdf", resumeLines: ["x"], profile: {}, skills: [] } };
  applySaved(S, { profile: PROFILE, resume: RESUME });
  assert.deepEqual(S.onb.profile, { name: "Ann Lee", title: "Designer", loc: "Berlin", years: "7", site: "ann.design", email: "ann@example.com" });
  assert.deepEqual(S.onb.skills, ["Figma", "Research"]);
  assert.deepEqual([S.onb.file, S.onb.resumeLines], ["ann.pdf", RESUME.lines]);
  applySaved(S, { profile: null, resume: null });
  assert.deepEqual([S.onb.file, S.onb.resumeLines], [false, null]);
  assert.equal(S.onb.profile.name, "Ann Lee", "no server profile: the page's own stays");
});

// ---- an existing account: confirmed fit rules, no stored resume and no stored profile ----
const EXISTING = { profile: null, resume: null, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] };

test("existing account: nothing on the server, nothing pushed on load, a later upload pushes both", async () => {
  const f = fakes({ state: EXISTING }); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  assert.deepEqual(sync.saved(), { profile: null, resume: null });
  const S = { onb: { file: false, resumeLines: null, profile: { name: "", title: "", loc: "", years: "", site: "", email: "" }, skills: [] } };
  applySaved(S, sync.saved());
  await f.fire();
  assert.equal(f.puts.length, 0, "nothing on load");
  assert.deepEqual([S.onb.file, S.onb.resumeLines], [false, null]);
  Object.assign(S.onb, { file: "ann.docx", resumeLines: ["Ann Lee", "Designer"] });
  mergeFound(S, { name: "Ann Lee", title: "Designer", loc: "Berlin", years: "7 years", site: "", email: "" }, ["Figma"]);
  sync.pushProfile(S); sync.pushResume(S);
  await f.fire();
  assert.deepEqual(f.puts.map((p) => [p.method, p.path]), [["PUT", "/api/me/state/profile"], ["PUT", "/api/me/state/resume"]]);
  assert.deepEqual(f.puts[0].body, { name: "Ann Lee", title: "Designer", location: "Berlin", years: "7 years", skills: ["Figma"] });
  assert.deepEqual(f.puts[1].body, { lines: ["Ann Lee", "Designer"], fileName: "ann.docx" });
});

test("mergeFound fills only empty details and adds new skills without duplicates", () => {
  const S = { onb: { profile: { name: "Ann", title: "", loc: " ", years: "9 years", site: "", email: "a@b.c" }, skills: ["Figma", "Research"] } };
  mergeFound(S, { name: "Other", title: "Designer", loc: "Berlin", years: "2 years", site: "ann.design", email: "x@y.z" }, ["figma", "Sketch", "Research", "Sketch"]);
  assert.deepEqual(S.onb.profile, { name: "Ann", title: "Designer", loc: "Berlin", years: "9 years", site: "ann.design", email: "a@b.c" });
  assert.deepEqual(S.onb.skills, ["Figma", "Research", "Sketch"]);
});

// ---- the real page ----
const KEY = "seekfolio-prototype-v2";
const stored = () => JSON.parse(localStorage.getItem(KEY));
openApp({ legacy: { blank: true, liveSaved: { "gh-1": true }, level: "Senior", onb: { file: "stale.pdf", resumeLines: ["stale line"], profile: { name: "Stale", title: "", loc: "", years: "", site: "", email: "" }, skills: ["Old"], setup: { Remote: true } } } });
let serverResume = RESUME;
server.handle = standardServer({
  "GET /api/me/state": async () => json(200, { ...STATE, resume: serverResume }),
  "DELETE /api/me/state/resume": () => { serverResume = null; return json(204, null); },
});
await import("../seekfolio-site/app.js");
await settle();

test("page: the server's profile and resume are shown, nothing is pushed on load, and the browser copy has no lines", async () => {
  assert.equal(sent("PUT", "/api/me/state/resume").length + sent("PUT", "/api/me/state/profile").length, 0);
  location.hash = "#/onb/resume"; await settle();
  assert.match($("main").textContent, /You already have a resume: ann\.pdf\. Replace it or continue\./);
  assert.equal($('[data-a="nav"][data-v="onb/check"]').disabled, false, "Continue is enabled");
  location.hash = "#/onb/check"; await settle();
  assert.equal($("#pf-name").value, "Ann Lee"); assert.equal($("#pf-loc").value, "Berlin");
  const local = stored();
  assert.equal(local.onb.resumeLines, null, "lines are not kept in this browser");
  assert.ok(!localStorage.getItem(KEY).includes("Led the design system"));
  assert.deepEqual(local.liveSaved, { "gh-1": true });
});

test("page: editing a detail pushes the profile once, with location", async () => {
  const input = $("#pf-name"); input.value = "Ann L."; input.dispatchEvent(new window.Event("input", { bubbles: true }));
  input.value = "Ann Lee-Park"; input.dispatchEvent(new window.Event("input", { bubbles: true }));
  await tick(1200);
  const puts = sent("PUT", "/api/me/state/profile");
  assert.equal(puts.length, 1);
  const body = JSON.parse(puts[0].body);
  assert.equal(body.name, "Ann Lee-Park"); assert.equal(body.location, "Berlin"); assert.equal("loc" in body, false);
  assert.equal(puts[0].headers["X-SeekFolio-CSRF"], "tok-1");
});

test("page: settings show the resume and Delete removes it from the account and the page", async () => {
  location.hash = "#/profile/settings"; await settle();
  assert.match($("main").textContent, /Your resume/);
  assert.match($("main").textContent, /ann\.pdf · 3 lines/);
  assert.match($("main").textContent, /Stored on your account so it is here when you sign in\. Delete it any time\./);
  await click($('[data-a="resumedelask"]'));
  await click($('.modal [data-a="resumedelete"]'));
  await tick(1200);
  assert.equal(sent("DELETE", "/api/me/state/resume").length, 1);
  assert.match($("main").textContent, /You have not added a resume yet/);
});

test("page: signing out clears the onboarding data and keeps the other saved keys", async () => {
  await click($('[data-a="signout"]'));
  const local = stored();
  assert.deepEqual([local.onb.file, local.onb.resumeLines, local.onb.skills, local.onb.profile.name], [false, null, [], ""]);
  assert.deepEqual(local.liveSaved, { "gh-1": true });
  assert.equal(local.level, "Senior");
  assert.equal(local.onb.setup.Remote, true);
});
