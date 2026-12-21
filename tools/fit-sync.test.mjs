// Fit rules sync (demand-crawl Task 7): the debounced push in sync.js on its own (fake timers, fake api), then the
// real app.js in jsdom for a returning user whose rules are confirmed: an edit pushes once, nothing is pushed on load,
// and the saved rules are shown. Run with: node --test tools/fit-sync.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { createSync, applyRules, fitPayload } from "../seekfolio-site/sync.js";
import { openApp, server, standardServer, json, calls, $, $$, click, tick, settle, sent } from "./account-harness.mjs";

const DEV = "dev@seekfolio.local";
const SAVED = { version: 1, confirmed: true, titles: { "Software Engineer": true, "Manager": false }, level: "Staff", salary: "$200,000", h1b: true };

function fakes({ email = "ann@example.com", state = { fitRules: null }, putFails = false } = {}) {
  const puts = [], timers = [];
  const api = {
    get: async (path) => { if (path === "/api/me/state") { if (state instanceof Error) throw state; return state; } throw new Error(path); },
    send: async (method, path, body) => { puts.push({ method, path, body }); if (putFails) { const e = new Error("500"); e.status = 500; throw e; } return body; },
  };
  const session = { load: async () => (email ? { id: "u", email, csrf: "t" } : null) };
  const t = { set: (f, ms) => { const h = { f, ms, live: true }; timers.push(h); return h; }, clear: (h) => { h.live = false; } };
  const fire = async () => { for (const h of timers.filter((x) => x.live)) { h.live = false; await h.f(); } };
  return { api, session, timers: t, puts, fire, all: timers };
}
const S = (extra = {}) => ({ titles: { "Product Designer": true }, level: "Senior", exp: "5 years", loc: "Remote or hybrid", country: "", region: "", city: "", salary: "$150,000", auth: "x", h1b: false, skills: { Figma: true }, moreRules: {}, jobState: {}, query: "never sent", ...extra });

test("pushFitRules waits one second, sends once for a burst, with confirmed true and only the fit fields", async () => {
  const f = fakes(); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushFitRules(S()); sync.pushFitRules(S({ level: "Staff" })); sync.pushFitRules(S({ level: "Lead" }));
  assert.equal(f.puts.length, 0, "nothing before the pause");
  assert.deepEqual(f.all.filter((h) => h.live).map((h) => h.ms), [1000], "one pending timer of one second");
  await f.fire();
  assert.equal(f.puts.length, 1);
  assert.equal(f.puts[0].path, "/api/me/state/fit-rules");
  assert.equal(f.puts[0].body.confirmed, true);
  assert.equal(f.puts[0].body.level, "Lead", "the latest rules");
  assert.equal("query" in f.puts[0].body || "jobState" in f.puts[0].body, false);
});

test("an account without confirmed rules never pushes on an edit; finishing onboarding does", async () => {
  const f = fakes({ state: { fitRules: { version: 1, confirmed: false, level: "Senior" } } });
  const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  assert.equal(sync.required(), true);
  sync.watch(S()); sync.watch(S({ level: "Staff" }));
  await f.fire();
  assert.equal(f.puts.length, 0, "browser defaults are never sent");
  sync.pushFitRules(S());
  assert.equal(sync.required(), false, "finishing unlocks the account at once");
  await f.fire();
  assert.equal(f.puts.length, 1);
  assert.equal(f.puts[0].body.confirmed, true);
});

test("no rules on the server at all is the same as unconfirmed", async () => {
  const sync = createSync({ ...fakes(), devEmail: DEV });
  await sync.init();
  assert.equal(sync.required(), true);
});

test("the dev user and a signed-out page are exempt: no gate, no push", async () => {
  for (const email of [DEV, null]) {
    const f = fakes({ email }); const sync = createSync({ ...f, devEmail: DEV });
    await sync.init();
    sync.pushFitRules(S()); sync.watch(S({ level: "Staff" }));
    await f.fire();
    assert.equal(sync.required(), false);
    assert.equal(f.puts.length, 0);
  }
});

test("when the state cannot be read there is no gate and no push", async () => {
  const f = fakes({ state: Object.assign(new Error("500"), { status: 500 }) }); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init();
  sync.pushFitRules(S()); sync.watch(S({ level: "Staff" }));
  await f.fire();
  assert.equal(sync.required(), false);
  assert.equal(f.puts.length, 0);
});

test("a confirmed account pushes only a change, not what it just read", async () => {
  const f = fakes({ state: { fitRules: SAVED } }); const sync = createSync({ ...f, devEmail: DEV });
  const saved = await sync.init();
  const page = S(); applyRules(page, saved); sync.adopt(page);
  assert.equal(page.level, "Staff"); assert.equal(page.h1b, true); assert.equal(page.query, "never sent");
  assert.deepEqual(page.titles, SAVED.titles);
  sync.watch(page); await f.fire();
  assert.equal(f.puts.length, 0, "just read, nothing to send");
  page.level = "Lead"; sync.watch(page); sync.watch(page);
  await f.fire();
  assert.equal(f.puts.length, 1, "one change, one push, however often the page renders");
});

test("a failed push is tried again a few times, a refusal is not", async () => {
  const f = fakes({ state: { fitRules: SAVED }, putFails: true }); const sync = createSync({ ...f, devEmail: DEV });
  await sync.init(); sync.pushFitRules(S());
  for (let i = 0; i < 6; i++) await f.fire();
  assert.equal(f.puts.length, 3);
});

test("fitPayload holds the fit fields only", () => {
  assert.deepEqual(Object.keys(fitPayload(S())).sort(), ["auth", "city", "country", "exp", "h1b", "level", "loc", "moreRules", "region", "salary", "skills", "titles"]);
});

// ---- the real page, a returning user with confirmed rules ----
openApp({ legacy: { level: "Senior" } });
server.handle = standardServer({ "GET /api/me/state": json(200, { profile: null, fitRules: SAVED, saved: [], applications: [] }) });
await import("../seekfolio-site/app.js");
await settle();

test("returning user: no onboarding, no push on load, and the saved rules are what the page shows", async () => {
  assert.ok(!location.hash.includes("welcome") && !location.hash.includes("onb"), `stays on the app (${location.hash})`);
  assert.equal(sent("PUT", "/api/me/state/fit-rules").length, 0);
  location.hash = "#/profile/fit"; await settle();
  assert.match($("main").textContent, /Software Engineer/);
  assert.equal($$('[data-a="title"]').find((b) => /Software Engineer/.test(b.textContent)).classList.contains("selected"), true);
});

test("returning user: editing a rule pushes once, a second later, with confirmed true", async () => {
  const chip = $$('[data-a="title"]').find((b) => /Manager/.test(b.textContent));
  await click(chip);
  await click($$('[data-a="title"]').find((b) => /Software Engineer/.test(b.textContent)));
  await click($$('[data-a="title"]').find((b) => /Software Engineer/.test(b.textContent)));
  assert.equal(sent("PUT", "/api/me/state/fit-rules").length, 0, "not yet");
  await tick(1200);
  const puts = sent("PUT", "/api/me/state/fit-rules");
  assert.equal(puts.length, 1, "three edits, one push");
  const body = JSON.parse(puts[0].body);
  assert.equal(body.confirmed, true);
  assert.equal(body.titles.Manager, true);
  assert.equal(body.titles["Software Engineer"], true);
  assert.equal(puts[0].headers["X-SeekFolio-CSRF"], "tok-1");
  await tick(1200);
  assert.equal(sent("PUT", "/api/me/state/fit-rules").length, 1, "and nothing more");
});

test("returning user: Replay onboarding keeps Save and finish later", async () => {
  location.hash = "#/onb/rules"; await settle();
  assert.match($("body").textContent, /Save and finish later/);
});
