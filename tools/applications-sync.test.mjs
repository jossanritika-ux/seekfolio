// A signed-in account's applications are kept on the server (seekfolio-site/applications.js): the real app.js in
// jsdom against a scripted /api/me/applications. Sign-in shows the account's applications and copies this browser's
// own once; marking applied POSTs, a status change PUTs, a removal DELETEs, dates are the real time, and a failed
// write keeps the page consistent. Run with: node --test tools/applications-sync.test.mjs
import { test, mock } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, $$, click, settle, reset } from "./account-harness.mjs";

const NOW = Date.parse("2026-12-27T15:00:00.000Z");
mock.timers.enable({ apis: ["Date"], now: NOW });
const DAY = (iso) => new Date(iso).toLocaleDateString(undefined, { month: "short", day: "numeric" });
const UUID = (n) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

// This browser: one application made here before applications were kept on the account (no server id), one the
// account already holds (same job, so it must not be sent again), and one with a server id the account no longer has.
const LOCAL = (id, extra = {}) => ({ id: id + "-app", mono: "AC", title: "Local " + id, company: "Acme " + id, day: 3, status: "Interview", resume: "Original", timeline: [["Dec 4", "Applied"]], messages: [], ...extra });
openApp({ legacy: {
  blank: true, apps: [LOCAL("loc1"), LOCAL("srv1"), LOCAL("gone1", { serverId: UUID(99) })],
  opened: [{ id: "a1", company: "Figma", title: "Product Designer" }, { id: "b2", company: "Initech", title: "UX Designer" }], jobState: { loc1: "applied", srv1: "applied", a1: "progress" },
} });

const store = { rows: [
  { id: UUID(1), jobId: "srv1", status: "Replied", timeline: [{ type: "job", title: "Server job", company: "Globex", resume: "Original" }, { type: "event", at: "2026-12-20T10:00:00Z", text: "Applied" }], createdAt: "2026-12-20T10:00:00Z", updatedAt: "2026-12-20T10:00:00Z" },
  // Copied by the first import, before applications had details: an old status and no timeline.
  { id: UUID(2), jobId: "old1", status: "applied", timeline: [], createdAt: "2025-11-03T09:00:00Z", updatedAt: "2025-11-03T09:00:00Z" },
], next: 10, fail: {} };
const failing = (key) => { if (store.fail[key]) { store.fail[key]--; return json(500, { error: "server" }); } return null; };
server.handle = standardServer({
  "GET /api/me/state": () => json(200, { profile: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: store.rows }),
  "POST /api/me/applications": (init) => failing("POST") || (() => { const b = JSON.parse(init.body); const row = { id: UUID(store.next++), ...b, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() }; store.rows.push(row); return json(201, row); })(),
});
const inner = server.handle;
server.handle = async (path, init = {}) => {
  const method = init.method || "GET", m = path.match(/^\/api\/me\/applications\/(.+)$/);
  if (m && (method === "PUT" || method === "DELETE")) {
    const bad = failing(method); if (bad) return bad;
    const i = store.rows.findIndex((r) => r.id === m[1]);
    if (i < 0) return json(404, { error: "not_found" });
    if (method === "DELETE") { store.rows.splice(i, 1); return json(204, null); }
    Object.assign(store.rows[i], JSON.parse(init.body)); return json(200, store.rows[i]);
  }
  return inner(path, init);
};
await import("../seekfolio-site/app.js");
await settle();

const text = () => $("body").textContent.replace(/\s+/g, " ");
const visit = async (h) => { location.hash = h; await settle(); };
const appCalls = (method) => calls.filter((c) => c.method === method && c.path.startsWith("/api/me/applications"));
const body = (c) => JSON.parse(c.body);
const pick = async (status) => { await click($('[data-a="ddtoggle"][data-v="appstatus"]')); await click($(`[data-a="ddpick"][data-v="${status}"]`)); };
const local = () => JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).apps;

test("sign-in: the account's applications are shown, with real dates", async () => {
  await visit("#/applied");
  const titles = $$(".app-row .t-heading-16").map((e) => e.textContent);
  assert.ok(titles.includes("Server job") && titles.includes("Local loc1") && titles.includes("Job"), titles.join());
  assert.equal(titles.filter((t) => t === "Server job" || t === "Local srv1").length, 1, "the account's copy of a job, once");
  assert.ok(!titles.includes("Local gone1"), "an id the account does not have is dropped");
  await visit("#/app/srv1-app");
  assert.match(text(), new RegExp(`Timeline${DAY("2026-12-20T10:00:00Z")}Applied`), "this year's date, without the year");
  await visit("#/app/old1-app");
  assert.match(text(), /Waiting/, "the first import's 'applied' is a waiting application");
  assert.match(text(), new RegExp(new Date("2025-11-03T09:00:00Z").toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" })), "another year's date has the year");
});

test("sign-in: this browser's own application is copied once, the one the account has is not", () => {
  const posts = appCalls("POST");
  assert.equal(posts.length, 1);
  assert.deepEqual(body(posts[0]), { jobId: "loc1", status: "Interview", timeline: [{ type: "job", title: "Local loc1", company: "Acme loc1", resume: "Original" }, { type: "event", at: "Dec 4", text: "Applied" }] });
  assert.equal(posts[0].headers["X-SeekFolio-CSRF"], "tok-1");
  assert.equal(store.rows.filter((r) => r.jobId === "loc1").length, 1);
  assert.equal(local().find((a) => a.id === "loc1-app").serverId, UUID(10), "the server's id is kept, so it is never sent again");
});

test("mark applied: one POST with the job, the resume and the real time", async () => {
  reset();
  await visit("#/live/a1");
  await click($('[data-a="markapplied"]'));
  await click($('[data-a="confirmmark"]'));
  const posts = appCalls("POST");
  assert.equal(posts.length, 1);
  assert.deepEqual(body(posts[0]), { jobId: "a1", status: "Waiting", timeline: [{ type: "job", title: "Product Designer", company: "Figma", resume: "Original" }, { type: "event", at: new Date(NOW).toISOString(), text: "Applied" }] });
  assert.equal(posts[0].headers["X-SeekFolio-CSRF"], "tok-1");
  await visit("#/app/a1-app");
  assert.match(text(), new RegExp(`Timeline${DAY(NOW)}Applied`));
  assert.doesNotMatch(text(), /\b(Dec 4|Dec 5|Nov 20|Dec 2)\b/);
  await visit("#/applied");
  const row = (name) => $$(".app-row").find((e) => e.textContent.includes(name)).textContent;
  assert.match(row("Figma"), /Day 0/);
  assert.match(row("Globex"), /Day 7/, "days counted from the real date it was applied");
});

test("status change: a PUT with the status and the whole timeline", async () => {
  await visit("#/app/a1-app");
  reset();
  await pick("Interview");
  const puts = appCalls("PUT");
  assert.equal(puts.length, 1);
  assert.equal(puts[0].path, "/api/me/applications/" + UUID(11));
  const b = body(puts[0]);
  assert.equal(b.status, "Interview");
  assert.deepEqual(b.timeline.at(-1), { type: "event", at: new Date(NOW).toISOString(), text: "Status changed to Interview" });
  assert.equal(b.timeline.length, 3);
  assert.ok(!("jobId" in b), "the server keeps the job id");
});

test("a failed change keeps the page's status, says so, and is sent again with the next change", async () => {
  reset(); store.fail.PUT = 1;
  await pick("Rejected");
  assert.match($(".toast").textContent, /Couldn’t save that change to your account/);
  assert.match(text(), /Change statusRejected/, "the page keeps what the user chose");
  await pick("Replied");
  const puts = appCalls("PUT");
  assert.equal(puts.length, 2);
  assert.deepEqual(body(puts[1]).timeline.slice(-2).map((e) => e.text), ["Status changed to Rejected", "Status changed to Replied"]);
  assert.equal(store.rows.find((r) => r.id === UUID(11)).status, "Replied");
});

test("a failed new application stays, says so, and is sent with the next change", async () => {
  reset(); store.fail.POST = 1;
  await visit("#/today"); // Today asks about every job opened on its company site
  await click($('[data-a="markapplied"][data-v="b2"]'));
  await click($('[data-a="confirmmark"]'));
  await visit("#/app/b2-app");
  assert.match($(".toast").textContent, /Couldn’t save this application to your account/);
  await pick("Replied");
  const posts = appCalls("POST");
  assert.equal(posts.length, 2, "the failed POST, then a POST again: there is no id to PUT to");
  assert.equal(body(posts[1]).status, "Replied");
  assert.equal(appCalls("PUT").length, 0);
  assert.equal(store.rows.filter((r) => r.jobId === "b2").length, 1);
});

test("remove: a DELETE; a failed one puts the application back", async () => {
  await visit("#/app/a1-app");
  reset(); store.fail.DELETE = 1;
  await click($('[data-a="appdelask"]'));
  await click($('[data-a="appdelete"]'));
  assert.equal(appCalls("DELETE").length, 1);
  assert.match($(".toast").textContent, /Couldn’t remove it from your account/);
  assert.ok($$(".app-row").some((e) => /Figma/.test(e.textContent)), "back on the list");
  await visit("#/app/a1-app");
  await click($('[data-a="appdelask"]'));
  await click($('[data-a="appdelete"]'));
  const dels = appCalls("DELETE");
  assert.equal(dels.length, 2);
  assert.equal(dels[1].path, "/api/me/applications/" + UUID(11));
  assert.ok(!store.rows.some((r) => r.jobId === "a1"));
  assert.ok(!$$(".app-row").some((e) => /Figma/.test(e.textContent)));
});
