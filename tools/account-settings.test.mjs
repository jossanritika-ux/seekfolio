// Tests for the account features in the app (accounts Task 12): Profile > Settings (job alerts, saved searches,
// download and delete, sign out) and the Save this search button on Jobs. The real app.js runs in jsdom
// against a scripted fake server (account-harness.mjs).
// Run with: node --test tools/account-settings.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, ME, calls, nav, blobs, downloads, $, $$, click, settle, sent, reset } from "./account-harness.mjs";

openApp();
server.handle = standardServer();
await import("../seekfolio-site/app.js");
const { filtersOf, nameOf } = await import("../seekfolio-site/account.js");

const settings = async () => { location.hash = "#/profile/settings"; await settle(); };
const jobs = async () => { location.hash = "#/jobs"; await settle(); };
const toastText = () => $(".toast")?.textContent.trim();
const radios = () => $$('[role="radio"][data-a="alertfreq"]');
const checked = () => radios().find((r) => r.getAttribute("aria-checked") === "true")?.dataset.v;

test("Today: with nothing saved in this browser there is no banner and nothing is sent to the account", async () => {
  await settle();
  assert.equal($('[aria-label="Copy saved data"]'), null);
  assert.equal(calls.some((c) => c.method !== "GET" && !/^\/api\/jobs\/(search|today)$/.test(c.path) /* reads, not writes */), false); // the page does look the account up on load (fit rules, Task 7)
});

test("Settings: job alerts show the choices, the current one, and the email (escaped)", async () => {
  await settings();
  assert.deepEqual(radios().map((r) => [r.dataset.v, r.textContent.trim()]),
    [["AFTER_CRAWL", "After each update"], ["DAILY", "Daily"], ["WEEKLY", "Weekly"], ["OFF", "Off"]]);
  assert.equal(checked(), "DAILY");
  const text = $("main").textContent;
  assert.match(text, /Sent to ann\+<b>x<\/b>@example\.com\. Every email has an unsubscribe link\./);
  assert.equal($("main").querySelector("b"), null, "the email is never rendered as markup");
  assert.match($("main").textContent, /Your preferences in this browser\./, "the existing settings are still there");
});

test("Settings: choosing a frequency saves it with the CSRF header and shows the new choice", async () => {
  reset();
  await click(radios().find((r) => r.dataset.v === "WEEKLY"));
  const [put] = sent("PUT", "/api/me/alerts");
  assert.equal(put.body, JSON.stringify({ frequency: "WEEKLY" }));
  assert.equal(put.headers["X-SeekFolio-CSRF"], "tok-1");
  assert.equal(checked(), "WEEKLY");
  assert.match(toastText(), /Job alerts saved/);
});

test("Settings: a failed save shows an error and keeps the old choice", async () => {
  const before = checked();
  server.handle = standardServer({ "PUT /api/me/alerts": json(500, { error: "boom" }) });
  await click(radios().find((r) => r.dataset.v === "OFF"));
  assert.equal(checked(), before);
  assert.match($('[role="alert"]').textContent, /Couldn’t save that/);
  server.handle = standardServer();
});

test("Settings: saved searches list with the empty state, then remove", async () => {
  assert.match($("main").textContent, /No saved searches yet/);
  // Save one from Jobs (the list is reloaded in the same page, so it shows up here without a refresh).
  await jobs();
  await click($('[data-a="savesearch"]'));
  await settings();
  const rows = $$('[data-a="searchdel"]');
  assert.equal(rows.length, 1);
  assert.match($("main").textContent, /Product Designer, UX Designer/);
  reset();
  await click(rows[0]);
  assert.equal(sent("DELETE", "/api/me/searches/11111111-1111-4111-8111-111111111111").length, 1);
  assert.equal(sent("DELETE", "/api/me/searches/11111111-1111-4111-8111-111111111111")[0].headers["X-SeekFolio-CSRF"], "tok-1");
  assert.match($("main").textContent, /No saved searches yet/);
});

test("Settings: a search name is escaped", async () => {
  server.handle = standardServer({ "POST /api/me/searches": (init) => json(201, { id: "22222222-2222-4222-8222-222222222222", name: "<img src=x onerror=alert(1)>", filters: { titles: ["<i>x</i>"] }, createdAt: "2026-12-20T00:00:00Z" }) });
  await jobs();
  await click($('[data-a="savesearch"]'));
  await settings();
  assert.equal($("main").querySelector("img"), null);
  assert.equal($("main").querySelector("i"), null);
  assert.ok($("main").textContent.includes("<img src=x onerror=alert(1)>"));
  server.handle = standardServer();
});

test("Settings: Your data ends with one caption linking the privacy policy and the terms", async () => {
  await settings();
  const caption = $$("main p.t-caption-12").find((p) => /Your rights and what we store/.test(p.textContent));
  assert.ok(caption, "the caption is in the Settings panels");
  assert.equal(caption.textContent, "Your rights and what we store: Privacy Policy · Terms");
  assert.deepEqual([...caption.querySelectorAll("a.link")].map((a) => [a.getAttribute("href"), a.textContent]),
    [["/privacy.html", "Privacy Policy"], ["/terms.html", "Terms"]]);
  const panel = caption.closest(".panel");
  assert.equal(panel.querySelector(".t-heading-16").textContent, "Your data");
  assert.equal(panel.lastElementChild, caption, "it is the last line of that panel");
});

test("Settings: Download my data saves the API's answer as a JSON file", async () => {
  await settings();
  reset();
  await click($('[data-a="acctexport"]'));
  assert.equal(sent("GET", "/api/me/export").length, 1);
  assert.equal(downloads.length, 1);
  assert.equal(downloads[0].name, "seekfolio-export.json");
  assert.equal(blobs[0].type, "application/json");
  const body = JSON.parse(await blobs[0].text());
  assert.deepEqual(body, { profile: { name: "A" }, searches: body.searches, account: { email: ME.email } });
});

test("Settings: Delete my account asks first, and calls the API only after the answer", async () => {
  reset();
  await click($('[data-a="acctdelask"]'));
  const dialog = $('[role="dialog"]');
  assert.ok(dialog, "a confirm dialog opens");
  assert.match(dialog.textContent, /Data is removed after 7 days/);
  assert.equal(sent("DELETE", "/api/me").length, 0, "nothing is sent before the answer");
  await click(dialog.querySelector('[data-a="closemodal"]'));
  assert.equal(sent("DELETE", "/api/me").length, 0, "Cancel sends nothing");
  assert.equal($('[role="dialog"]'), null);
  assert.equal(nav.length, 0);

  await click($('[data-a="acctdelask"]'));
  await click($('[role="dialog"] [data-a="acctdelete"]'));
  assert.equal(sent("DELETE", "/api/me").length, 1);
  assert.equal(sent("DELETE", "/api/me")[0].headers["X-SeekFolio-CSRF"], "tok-1");
  assert.deepEqual(nav, [["assign", "/login.html"]]);
});

test("Settings: a failed delete says so and stays on the page", async () => {
  reset();
  server.handle = standardServer({ "DELETE /api/me": json(500, { error: "boom" }) });
  await settings();
  await click($('[data-a="acctdelask"]'));
  await click($('[role="dialog"] [data-a="acctdelete"]'));
  assert.match(toastText(), /Couldn’t delete your account/);
  assert.equal(nav.length, 0);
  server.handle = standardServer();
});

test("Settings: Sign out posts the logout, then goes to the login page", async () => {
  reset();
  await settings();
  await click($('[data-a="signout"]'));
  const [out] = sent("POST", "/api/auth/logout");
  assert.equal(out.headers["X-SeekFolio-CSRF"], "tok-1");
  assert.deepEqual(nav, [["assign", "/login.html"]]);
});

test("Jobs: Save this search is disabled with no filter, and sends the mapped filters otherwise", async () => {
  server.handle = standardServer();
  await jobs();
  const chips = () => $$('[data-a="title"]');
  for (let on; (on = chips().find((c) => c.classList.contains("selected")));) await click(on);
  assert.equal($('[data-a="savesearch"]').disabled, true, "no filter set");
  reset();
  await click($('[data-a="savesearch"]'));
  assert.equal(sent("POST", "/api/me/searches").length, 0, "a disabled button sends nothing");

  await click(chips().find((c) => c.dataset.v === "UX Designer"));
  assert.equal($('[data-a="savesearch"]').disabled, false);
  await click($('[data-a="savesearch"]'));
  const [post] = sent("POST", "/api/me/searches");
  assert.deepEqual(JSON.parse(post.body), { name: "UX Designer", filters: { titles: ["UX Designer"] } });
  assert.equal(post.headers["X-SeekFolio-CSRF"], "tok-1");
  assert.match(toastText(), /Search saved/);
});

test("Jobs: the API's refusal is shown", async () => {
  await jobs();
  for (const [status, error, shown] of [[409, "limit_reached", /up to 20 saved searches/], [400, "invalid", /can’t be saved/], [500, "boom", /Couldn’t save the search/]]) {
    server.handle = standardServer({ "POST /api/me/searches": json(status, { error }) });
    await click($('[data-a="savesearch"]'));
    assert.match(toastText(), shown);
  }
  server.handle = standardServer();
});

test("filtersOf maps the page's filter state to the API's allow-list, and leaves out what is not a filter", () => {
  const S = { titles: { "Product Designer": true, "UX Designer": false, Manager: true }, country: "de", region: "Berlin", city: "Berlin", loc: "Remote only", salary: "$150,000" };
  assert.deepEqual(filtersOf(S), { titles: ["Product Designer", "Manager"], countries: ["DE"], regions: ["Berlin"], cities: ["Berlin"], workMode: "remote" });
  assert.deepEqual(filtersOf({ titles: {}, country: "", region: "Berlin", city: "x", loc: "Remote or hybrid", salary: "$200,000" }), {}, "a state or city counts only with a country; two modes and the salary floor are not filters");
  assert.deepEqual(filtersOf({ titles: {}, loc: "On-site" }), { workMode: "onsite" });
  assert.deepEqual(filtersOf({ titles: {}, loc: "Hybrid" }), { workMode: "hybrid" });
  assert.ok(nameOf({ titles: ["x".repeat(300)] }).length <= 100);
  assert.equal(nameOf({}), "My search");
});

test("Settings: with alerts Off (the default for a new account) the helper text says they are off until you pick a frequency", async () => {
  await settings();
  assert.doesNotMatch($("main").textContent, /Alerts are off until you pick/, "a user who has alerts on is not told they are off");
  await click(radios().find((r) => r.dataset.v === "OFF"));
  assert.equal(checked(), "OFF");
  assert.match($("main").textContent, /Alerts are off until you pick how often\./);
  await click(radios().find((r) => r.dataset.v === "DAILY"));
  assert.doesNotMatch($("main").textContent, /Alerts are off until you pick/);
});
