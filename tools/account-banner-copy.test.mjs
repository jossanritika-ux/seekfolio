// Tests for the offer to copy this browser's saved data into the account, "Copy them" half (accounts Task 12).
// The real app.js runs in jsdom against a fake server; this browser holds saved jobs and an application.
// Run with: node --test tools/account-banner-copy.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, click, settle, reset } from "./account-harness.mjs";

const legacy = {
  titles: { "Product Designer": true }, level: "Senior",
  liveSaved: { s1: { id: "s1" }, "bad id": { id: "bad id" } }, jobState: { c: "progress" }, opened: [],
  onb: { profile: { name: "R", title: "PD", loc: "Seattle", years: "5 years", site: "r.design", email: "r@x.y" }, skills: ["Figma"] },
};
openApp({ legacy });
server.handle = standardServer({ "PUT /api/me/state/fit-rules": json(500, { error: "boom" }) });
await import("../seekfolio-site/app.js");
await settle();

const banner = () => $('[aria-label="Copy saved data"]');
const writes = () => calls.filter((c) => c.method !== "GET" && !/^\/api\/jobs\/(search|today)$/.test(c.path) /* reads, not writes */).map((c) => `${c.method} ${c.path}`);

test("Copy them: a failure keeps the offer, with a message, and loses nothing", async () => {
  await click(banner().querySelector('[data-a="importyes"]'));
  assert.deepEqual(writes(), ["PUT /api/me/state/fit-rules"], "it stopped at the failure; the blanked local profile is never sent");
  assert.match(banner().textContent, /Couldn’t copy them right now/);
  assert.equal(banner().querySelector('[data-a="importyes"]').disabled, false, "it can be tried again");
  assert.equal(localStorage.getItem("seekfolio-import-done:u1"), null, "not marked as copied");
});

test("Copy them: calls the API in order, then shows a one-line result", async () => {
  server.handle = standardServer();
  reset();
  await click(banner().querySelector('[data-a="importyes"]'));
  assert.deepEqual(writes(), ["PUT /api/me/state/fit-rules", "POST /api/me/saved/s1", "POST /api/me/applications"]);
  assert.ok(calls.filter((c) => c.method !== "GET").every((c) => c.headers["X-SeekFolio-CSRF"] === "tok-1"));
  const done = $('.banner[role="status"]');
  assert.match(done.textContent, /Copied 1 saved job and 1 application to your account\./);
  assert.equal(banner(), null);
  assert.ok(localStorage.getItem("seekfolio-import-done:u1"));
});

test("Copy them: the result can be dismissed", async () => {
  await click($('.banner[role="status"] [data-a="importno"]'));
  assert.equal($('.banner[role="status"]'), null);
});
