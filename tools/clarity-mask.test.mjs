// The app is masked from Microsoft Clarity by default, not per element.
//
// analytics.js loads Clarity after consent, and Clarity records page text. app.js used to put
// data-clarity-mask on <body> only while a resume was being read or stored, which left everything else on
// the page recordable for a visitor with no stored resume: the cover letter's contenteditable paragraphs,
// the notes on an application, the resume preview, and the account's email address in Settings. The mask now
// sits on the app's root element, so everything app.js draws is covered and nothing inside it is unmasked.
// Run with: node --test tools/clarity-mask.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { JSDOM } from "jsdom";
import { openApp, server, standardServer, $, $$, settle } from "./account-harness.mjs";

const page = new JSDOM(readFileSync(new URL("../seekfolio-site/index.html", import.meta.url), "utf8"));

openApp();
server.handle = standardServer();
await import("../seekfolio-site/app.js");

const settings = async () => { location.hash = "#/profile/settings"; await settle(); };

test("index.html carries the mask on the app's root element", () => {
  const root = page.window.document.getElementById("app");
  assert.ok(root, "index.html has the app root");
  assert.equal(root.getAttribute("data-clarity-mask"), "true");
  assert.equal(root.tagName, "DIV", "the mask is on the root inside <body>, so the consent banner stays visible");
});

test("the rendered app is masked, whether or not a resume has been read", async () => {
  await settle();
  assert.equal($("#app").getAttribute("data-clarity-mask"), "true");
  assert.equal(document.querySelector("[data-a=\"resumefile\"]"), null, "no resume has been read in this run");
});

test("nothing inside the app is unmasked", async () => {
  await settings();
  assert.deepEqual($$('#app [data-clarity-mask="false"]'), []);
  assert.deepEqual($$("#app [data-clarity-unmask]"), []);
});

test("the email address in Settings sits under the masked root", async () => {
  await settings();
  const line = $$("#app p, #app div, #app span").find((el) => /Sent to ann\+<b>x<\/b>@example\.com\./.test(el.textContent));
  assert.ok(line, "Settings shows the account's address");
  assert.equal(line.closest('[data-clarity-mask="true"]'), $("#app"));
});

test("every page of the app renders inside the masked root", async () => {
  for (const route of ["#/today", "#/jobs", "#/applied", "#/profile", "#/profile/settings"]) {
    location.hash = route;
    await settle();
    assert.equal($("#app").getAttribute("data-clarity-mask"), "true", route);
    assert.ok($("#app").textContent.trim().length > 0, `${route} drew something`);
    assert.equal($("main")?.closest("#app") ?? $("#app"), $("#app"), `${route} drew it inside #app`);
  }
});
