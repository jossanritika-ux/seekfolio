// Tests for what the import offers and sends (accounts Task 12): session.hasLocalState / importLocalState against
// the server's rules (StateValidator), and the error code api.js puts on a failed call.
// Run with: node --test tools/account-import.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const { createApi } = await import("../seekfolio-site/api.js");
const { createSession } = await import("../seekfolio-site/session.js");

const res = (status, body) => ({ ok: status >= 200 && status < 300, status, json: async () => body });
const LEGACY = {
  titles: { "Product Designer": true }, level: "Senior", exp: "5 years", loc: "Remote only", country: "DE", region: "", city: "", salary: "$150,000", auth: "US citizen", h1b: false,
  skills: { Figma: true }, moreRules: { onsite: false },
  jobState: { a: "saved", b: "hidden", c: "progress" }, opened: [{ id: "d", company: "X", title: "Y" }],
  liveSaved: { s1: { id: "s1" }, s2: { id: "s2" } },
  onb: { profile: { name: "R", title: "PD", loc: "Seattle", years: "5 years", site: "r.design", email: "r@x.y" }, skills: ["Figma"] },
};
const storageWith = (state) => { const s = new JSDOM("", { url: "http://localhost:8080/" }).window.localStorage; if (state) s.setItem("seekfolio-prototype-v2", JSON.stringify(state)); return s; };
// `refuse(path)` returns a status to answer with, or null for the usual 204.
function setup(storage, refuse = () => null) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, method: init.method, body: init.body });
    if (path === "/api/me") return res(200, { id: "u1", email: "a@b.c", alertFrequency: "DAILY", csrf: "tok-1" });
    const status = refuse(path, init);
    return status ? res(status, { error: "x" }) : res(204, null);
  };
  const session = createSession({ storage, onSignedOut: () => {} });
  session.bind(createApi({ fetchImpl, session }));
  return { session, calls };
}

test("a failed call carries the API's error code on the thrown error", async () => {
  const session = createSession({ storage: storageWith(null), onSignedOut: () => {} });
  const api = createApi({ session, fetchImpl: async (path) => (path === "/api/me" ? res(200, { csrf: "t" }) : res(409, { error: "limit_reached" })) });
  session.bind(api);
  await assert.rejects(api.send("POST", "/api/me/searches", {}), (e) => e.status === 409 && e.code === "limit_reached");
});

test("hasLocalState: true only for saved jobs or applications that were not copied; sends nothing", async () => {
  const withJobs = setup(storageWith(LEGACY));
  assert.equal(await withJobs.session.hasLocalState(), true);
  assert.equal(withJobs.calls.some((c) => c.method !== "GET"), false);
  const only = setup(storageWith({ ...LEGACY, jobState: {}, opened: [], liveSaved: {} }));
  assert.equal(await only.session.hasLocalState(), false, "the sample profile and fit rules alone are not worth a prompt");
  assert.equal(only.calls.length, 0, "no call at all when there is nothing to offer");
  assert.equal(await setup(storageWith(null)).session.hasLocalState(), false);
  const storage = storageWith(LEGACY);
  await setup(storage).session.importLocalState(async () => true);
  assert.equal(await setup(storage).session.hasLocalState(), false, "already copied");
});

test("import trims what the server's rules would refuse and counts what it leaves out", async () => {
  const long = "x".repeat(3000);
  const storage = storageWith({
    ...LEGACY,
    onb: { profile: { name: long, title: "T\u0000", loc: 5, years: 7, site: undefined, email: "r@x.y" }, skills: ["Figma", 3, long] },
    titles: { [long]: true }, level: long,
    liveSaved: { good: {}, "has space": {}, "../x": {}, tooLong: {} },
    jobState: { ok1: "applied", bad: "7 days", ok1b: "progress", dup: "progress" },
    opened: [{ id: "dup" }],
  });
  const { session, calls } = setup(storage, (path) => (path === "/api/me/saved/good" ? 404 : null));
  const out = await session.importLocalState(async () => true);
  const body = (m, p) => JSON.parse(calls.find((c) => c.method === m && c.path === p).body);
  const profile = body("PUT", "/api/me/state/profile");
  assert.equal(profile.name.length, 2000);
  assert.equal(profile.title, "T");
  assert.equal(profile.years, 7);
  assert.ok(!("location" in profile) && !("site" in profile), "values that are not text are left out");
  assert.deepEqual(profile.skills.map((k) => k.length), [5, 2000], "a skill that is not text is dropped, the rest is clipped");
  const rules = body("PUT", "/api/me/state/fit-rules");
  assert.equal(rules.level.length, 2000);
  assert.deepEqual(Object.keys(rules.titles).map((k) => k.length), [100]);
  assert.deepEqual(calls.filter((c) => c.path.startsWith("/api/me/saved/")).map((c) => c.path), ["/api/me/saved/good", "/api/me/saved/tooLong"],
    "ids the server cannot take are never sent");
  assert.deepEqual(calls.filter((c) => c.path === "/api/me/applications").map((c) => JSON.parse(c.body)),
    [{ jobId: "ok1", status: "applied" }, { jobId: "ok1b", status: "progress" }, { jobId: "dup", status: "progress" }]);
  assert.deepEqual(out, { status: "imported", saved: 1, applications: 3, skipped: 1 }, "the refused saved job is counted, not fatal");
});

test("import never sends a blank local profile, so it cannot replace the account's stored one", async () => {
  const blank = { name: "", title: "", loc: "", years: "", site: "", email: "" };
  const { session, calls } = setup(storageWith({ ...LEGACY, onb: { profile: blank, skills: [] } }));
  const out = await session.importLocalState(async () => true);
  assert.equal(out.status, "imported");
  assert.equal(calls.some((c) => c.path === "/api/me/state/profile"), false);
  assert.equal(calls.some((c) => c.path === "/api/me/state/fit-rules"), true, "the rest is still copied");
});

test("import stops, and can be tried again, when the server fails", async () => {
  const storage = storageWith(LEGACY);
  const { session } = setup(storage, (path) => (path === "/api/me/state/fit-rules" ? 500 : null));
  await assert.rejects(session.importLocalState(async () => true), (e) => e.status === 500);
  assert.equal(await setup(storage).session.hasLocalState(), true, "not marked as copied");
});
