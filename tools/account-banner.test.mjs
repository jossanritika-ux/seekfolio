// Tests for the offer to copy this browser's saved data into the account, "Not now" half (accounts Task 12), and for
// the Settings retry when the account cannot be loaded. The real app.js runs in jsdom against a fake server; this
// browser holds saved jobs. ("Copy them" is in account-banner-copy.test.mjs: the banner is checked once per page load.)
// Run with: node --test tools/account-banner.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, calls, $, click, settle, reset } from "./account-harness.mjs";

openApp({ legacy: { liveSaved: { s1: { id: "s1" } }, jobState: { c: "progress" } } });
server.handle = standardServer({ "GET /api/me/searches": json(500, { error: "boom" }) });
await import("../seekfolio-site/app.js");
await settle();

const banner = () => $('[aria-label="Copy saved data"]');

test("Today: with saved jobs in this browser the banner asks, and sends nothing yet", async () => {
  assert.ok(banner(), "the banner is shown");
  assert.match(banner().textContent, /You have saved jobs and settings in this browser\. Copy them to your account\?/);
  assert.deepEqual([...banner().querySelectorAll("button")].map((b) => b.textContent.trim()), ["Copy them", "Not now"]);
  assert.equal(calls.some((c) => c.method !== "GET" && !/^\/api\/jobs\/(search|today)$/.test(c.path) /* reads, not writes */), false);
});

test("Today: Not now hides it for this visit, still sending nothing", async () => {
  await click(banner().querySelector('[data-a="importno"]'));
  assert.equal(banner(), null);
  location.hash = "#/jobs"; await settle();
  location.hash = "#/today"; await settle();
  assert.equal(banner(), null, "it stays hidden when coming back to Today in the same visit");
  assert.equal(calls.some((c) => c.method !== "GET" && !/^\/api\/jobs\/(search|today)$/.test(c.path) /* reads, not writes */) /* the search only reads */, false);
});

test("Settings: when the account cannot be loaded there is a retry that loads it", async () => {
  location.hash = "#/profile/settings"; await settle();
  assert.match($("main").textContent, /Couldn’t load your account details/);
  server.handle = standardServer();
  reset();
  await click($('[data-a="acctretry"]'));
  assert.match($("main").textContent, /Job alerts/);
  assert.match($("main").textContent, /No saved searches yet/);
});
