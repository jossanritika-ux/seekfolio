// applications.js on its own: the sign-in merge sends this browser's applications once and never twice, the server
// shape stays inside StateValidator's limits, and the first-copy import (session.js) does not send an application
// the Applied list already keeps. Run with: node --test tools/applications-merge.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const { createAppSync, toServer, fromServer, shortDate } = await import("../seekfolio-site/applications.js");
const { createSession } = await import("../seekfolio-site/session.js");
const { createApi } = await import("../seekfolio-site/api.js");

function fakeApi() {
  const calls = [], rows = [];
  let n = 0;
  return { calls, rows, send: async (method, path, body) => {
    calls.push({ method, path, body });
    if (method === "POST") { const row = { id: `00000000-0000-4000-8000-${String(++n).padStart(12, "0")}`, ...body, createdAt: "2026-12-27T00:00:00Z" }; rows.push(row); return row; }
    return null;
  } };
}
const app = (id, extra = {}) => ({ id: id + "-app", mono: "C ", title: "T " + id, company: "C " + id, day: 0, status: "Waiting", resume: "Original", timeline: [["2026-12-26T10:00:00.000Z", "Applied"]], messages: [], ...extra });

test("this browser's applications are sent once: a second sign-in sends nothing and shows no duplicate", async () => {
  const api = fakeApi(), sync = createAppSync({ api });
  const first = sync.load([app("j1"), app("j2")], [], { userId: "u1" });
  await sync.idle();
  assert.equal(api.calls.length, 2);
  const kept = JSON.parse(JSON.stringify(first)); // what this browser keeps
  const again = createAppSync({ api }).load(kept, api.rows, { userId: "u1" });
  await sync.idle();
  assert.equal(api.calls.length, 2, "nothing sent the second time");
  assert.deepEqual(again.map((a) => a.id).sort(), ["j1-app", "j2-app"]);
});

test("someone else's unsent application on this browser is not sent for this account", async () => {
  const api = fakeApi();
  const out = createAppSync({ api }).load([app("j1", { owner: "u2", unsent: true })], [], { userId: "u1" });
  assert.equal(out.length, 0);
  assert.equal(api.calls.length, 0);
});

test("an account copy with no details is filled in from this browser's, with a PUT, not a second POST", async () => {
  const api = fakeApi(), sync = createAppSync({ api });
  const out = sync.load([app("j1", { status: "Interview" })], [{ id: "00000000-0000-4000-8000-000000000009", jobId: "j1", status: "applied", timeline: [], createdAt: "2026-12-01T00:00:00Z" }], { userId: "u1" });
  await sync.idle();
  assert.equal(out.length, 1);
  assert.deepEqual(api.calls.map((c) => [c.method, c.path]), [["PUT", "/api/me/applications/00000000-0000-4000-8000-000000000009"]]);
  assert.equal(api.calls[0].body.status, "Interview");
});

test("the server shape stays within its limits and reads back the same", () => {
  const long = "x".repeat(2500);
  const a = app("j1", { title: long + "\u0000", timeline: Array.from({ length: 250 }, (_, i) => [`2026-12-26T10:00:${String(i % 60).padStart(2, "0")}.000Z`, "e" + i]), messages: [["2026-12-26T11:00:00.000Z", "To X", "hi"]] });
  const b = toServer(a);
  assert.deepEqual(Object.keys(b), ["jobId", "status", "timeline"]);
  assert.equal(b.timeline.length, 200);
  assert.equal(b.timeline[0].title.length, 2000);
  assert.ok(!b.timeline[0].title.includes("\u0000"));
  assert.deepEqual(b.timeline.at(-1), { type: "message", at: "2026-12-26T11:00:00.000Z", to: "To X", text: "hi" });
  const back = fromServer({ id: "00000000-0000-4000-8000-000000000001", ...toServer(app("j2")), createdAt: "2026-12-26T10:00:00Z" });
  assert.deepEqual({ ...back, serverId: undefined, appliedAt: undefined, full: undefined, day: undefined }, { ...app("j2"), serverId: undefined, appliedAt: undefined, full: undefined, day: undefined });
  assert.equal(fromServer({ id: "x", jobId: "j3", status: "opened", timeline: [] }), null, "an opened job is not an application");
});

test("shortDate: the reader's locale, the year only when it is not this year, other text as it is", () => {
  const now = new Date("2026-12-27T12:00:00Z");
  assert.equal(shortDate("2026-12-27T12:00:00.000Z", now), new Date("2026-12-27T12:00:00Z").toLocaleDateString(undefined, { month: "short", day: "numeric" }));
  assert.match(shortDate("2025-11-03T12:00:00.000Z", now), /2025/);
  assert.equal(shortDate("Dec 4", now), "Dec 4");
});

test("the first-copy import leaves out jobs the Applied list keeps on the account", async () => {
  const storage = new JSDOM("", { url: "http://localhost:8080/" }).window.localStorage;
  storage.setItem("seekfolio-prototype-v2", JSON.stringify({ jobState: { j1: "applied", j2: "progress" }, apps: [app("j1")], onb: { profile: {} } }));
  const calls = [];
  const session = createSession({ storage, onSignedOut: () => {} });
  session.bind(createApi({ session, fetchImpl: async (path, init) => { calls.push({ path, method: init.method, body: init.body }); return { ok: true, status: path === "/api/me" ? 200 : 204, json: async () => ({ id: "u1", csrf: "t" }) }; } }));
  await session.importLocalState(async () => true);
  assert.deepEqual(calls.filter((c) => c.path === "/api/me/applications").map((c) => JSON.parse(c.body)), [{ jobId: "j2", status: "progress" }]);
});
