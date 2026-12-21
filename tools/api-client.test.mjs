// Tests for the API client and session plumbing (accounts Task 9).
// Run with: node --test tools/api-client.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
//
// api.js and session.js are plain modules; each test builds a fresh client around a scripted fake server.
// No markup is involved: the last test loads live.js's jobs call through the real wrapper.
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const { window } = new JSDOM(`<!doctype html><html><body></body></html>`, { url: "http://localhost:8080/" });
const { createApi } = await import("../seekfolio-site/api.js");
const { createSession } = await import("../seekfolio-site/session.js");

const res = (status, body) => ({ ok: status >= 200 && status < 300, status, json: async () => body });

// A fake server: `signedIn` flips when the dev endpoint is allowed; every call is logged.
function setup({ dev = "off", signedIn = true, storage = window.localStorage } = {}) {
  const calls = [];
  let isIn = signedIn;
  const fetchImpl = async (path, init) => {
    calls.push({ path, method: init.method, headers: init.headers, body: init.body, credentials: init.credentials });
    if (path === "/api/auth/dev") {
      if (dev === "off") return res(404, { error: "not_found" });
      isIn = true; return res(dev === "204" ? 204 : 200, null);
    }
    if (!isIn) return res(401, { error: "unauthenticated" });
    if (path === "/api/me") return res(200, { id: "u1", email: "a@b.c", alertFrequency: "OFF", csrf: "tok-1" });
    return res(200, { ok: true, path });
  };
  const handled = [];
  const session = createSession({ storage, onSignedOut: () => handled.push(1) });
  const api = createApi({ fetchImpl, session });
  session.bind(api);
  return { api, session, calls, handled };
}

test("reads carry no CSRF header; writes carry the value from GET /api/me; the cookie is sent same-origin", async () => {
  const { api, calls } = setup();
  await api.get("/api/jobs");
  await api.send("PUT", "/api/me/state/profile", { name: "A" });
  const read = calls.find((c) => c.path === "/api/jobs");
  const write = calls.find((c) => c.path === "/api/me/state/profile");
  assert.equal(read.headers["X-SeekFolio-CSRF"], undefined);
  assert.equal(write.headers["X-SeekFolio-CSRF"], "tok-1");
  assert.equal(write.headers["Content-Type"], "application/json");
  assert.equal(write.body, JSON.stringify({ name: "A" }));
  assert.ok(calls.every((c) => c.credentials === "same-origin"));
  assert.equal(calls.filter((c) => c.path === "/api/me").length, 1, "me is loaded once and kept");
});

test("a 401 calls the signed-out handler once, however many calls fail", async () => {
  const { api, calls, handled } = setup({ signedIn: false });
  for (let i = 0; i < 3; i++) await assert.rejects(api.get("/api/jobs"), (e) => e.status === 401);
  assert.equal(handled.length, 1);
  assert.equal(calls.filter((c) => c.path === "/api/auth/dev").length, 1, "dev sign-in is tried once per page load");
});

test("a 404 from the dev endpoint (production) leaves the app signed out", async () => {
  const { api, session, calls, handled } = setup({ signedIn: false, dev: "off" });
  await assert.rejects(api.get("/api/jobs"), (e) => e.status === 401);
  assert.equal(await session.load(), null);
  assert.equal(handled.length, 1);
  assert.equal(calls.filter((c) => c.path === "/api/jobs").length, 1, "no retry after a 404");
});

for (const dev of ["200", "204"]) {
  test(`dev sign-in (${dev}) after a 401 retries the call once and stays signed in`, async () => {
    const { api, calls, handled } = setup({ signedIn: false, dev });
    const out = await api.get("/api/jobs");
    assert.deepEqual(out, { ok: true, path: "/api/jobs" });
    const dc = calls.find((c) => c.path === "/api/auth/dev");
    assert.equal(dc.body, JSON.stringify({ email: "dev@seekfolio.local" }));
    assert.equal(dc.headers["X-SeekFolio-CSRF"], undefined);
    assert.equal(calls.filter((c) => c.path === "/api/jobs").length, 2);
    assert.equal(handled.length, 0);
  });
}

test("a write while signed out never reaches the server without a CSRF value", async () => {
  const { api, calls } = setup({ signedIn: false });
  await assert.rejects(api.send("POST", "/api/me/saved/x"), (e) => e.status === 401);
  assert.equal(calls.some((c) => c.path === "/api/me/saved/x"), false);
});

// ---- localStorage import ----
const LEGACY = {
  titles: { "Product Designer": true }, level: "Senior", exp: "5 years", loc: "Remote only", country: "DE", region: "", city: "", salary: "$150,000", auth: "US citizen", h1b: false,
  skills: { Figma: true }, moreRules: { onsite: false },
  jobState: { a: "saved", b: "hidden", c: "progress" }, opened: [{ id: "d", company: "X", title: "Y" }],
  liveSaved: { s1: { id: "s1" }, s2: { id: "s2" } },
  onb: { profile: { name: "R", title: "PD", loc: "Seattle", years: "5 years", site: "r.design", email: "r@x.y" }, skills: ["Figma"] },
};
const seed = () => { const s = new JSDOM("", { url: "http://localhost:8080/" }).window.localStorage; s.setItem("seekfolio-prototype-v2", JSON.stringify(LEGACY)); return s; };

test("import maps every legacy key to the account endpoints", async () => {
  const { session, calls } = setup({ storage: seed() });
  assert.deepEqual(await session.importLocalState(async () => true), { status: "imported", saved: 3, applications: 2, skipped: 0 });
  const sent = (m, p) => calls.filter((c) => c.method === m && c.path === p).map((c) => JSON.parse(c.body || "null"));
  const [profile] = sent("PUT", "/api/me/state/profile");
  assert.deepEqual(profile, { name: "R", title: "PD", years: "5 years", email: "r@x.y", site: "r.design", location: "Seattle", skills: ["Figma"] });
  const [rules] = sent("PUT", "/api/me/state/fit-rules");
  assert.equal(rules.level, "Senior"); assert.deepEqual(rules.skills, { Figma: true }); assert.equal(rules.country, "DE");
  assert.deepEqual(calls.filter((c) => c.path.startsWith("/api/me/saved/")).map((c) => c.path).sort(), ["/api/me/saved/a", "/api/me/saved/s1", "/api/me/saved/s2"]);
  assert.deepEqual(sent("POST", "/api/me/applications"), [{ jobId: "c", status: "progress" }, { jobId: "d", status: "opened" }]);
  assert.ok(calls.filter((c) => c.method !== "GET" && c.path !== "/api/auth/dev").every((c) => c.headers["X-SeekFolio-CSRF"] === "tok-1"));
});

test("import sends nothing if the user declines, and can still run later", async () => {
  const storage = seed();
  const { session, calls } = setup({ storage });
  assert.deepEqual(await session.importLocalState(async () => false), { status: "declined" });
  assert.equal(calls.some((c) => c.method !== "GET"), false);
  assert.deepEqual(await session.importLocalState(async () => true), { status: "imported", saved: 3, applications: 2, skipped: 0 });
});

test("import is idempotent: the second run sends nothing and does not ask", async () => {
  const storage = seed();
  const first = setup({ storage });
  await first.session.importLocalState(async () => true);
  const second = setup({ storage });
  let asked = false;
  assert.deepEqual(await second.session.importLocalState(async () => { asked = true; return true; }), { status: "already" });
  assert.equal(asked, false);
  assert.equal(second.calls.some((c) => c.method !== "GET"), false);
});

test("import with no old state does nothing", async () => {
  const { session, calls } = setup({ storage: new JSDOM("", { url: "http://localhost:8080/" }).window.localStorage });
  assert.deepEqual(await session.importLocalState(async () => true), { status: "nothing" });
  assert.equal(calls.some((c) => c.method !== "GET"), false);
});
