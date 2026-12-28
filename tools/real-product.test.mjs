// The hosted site is a real product: a signed-in account on seekfolio.org sees no "Demo:" banner, no sample-data
// line, no Demo controls, and no button that only pretends (Hunter lookups, AI edits, sending a message). Messages
// are copied and sent by the person; nothing is recorded as sent. Run with: node --test tools/real-product.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, click, settle } from "./account-harness.mjs";

const window = openApp({ url: "https://seekfolio.org/" });
window.localStorage.setItem("seekfolio-signed-in", "1"); // a browser that signed in before: no jump to sign-in
const copied = [];
Object.defineProperty(window.navigator, "clipboard", { value: { writeText: async (t) => { copied.push(t); } }, configurable: true });
server.handle = standardServer({
  "GET /api/me": json(200, { id: "u1", email: "zed@example.com", alertFrequency: "OFF", csrf: "tok" }),
  "GET /api/me/state": json(200, { profile: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

const text = () => $("body").textContent.replace(/\s+/g, " ");
const visit = async (h) => { location.hash = h; await settle(); };
const saved = () => JSON.parse(localStorage.getItem("seekfolio-prototype-v2"));

test("no Demo banner, sample-data line or Demo controls on any page", async () => {
  for (const h of ["#/today", "#/jobs", "#/live/a1", "#/applied", "#/profile/fit", "#/profile/accounts", "#/profile/settings", "#/profile/resume"]) {
    await visit(h);
    assert.doesNotMatch(text(), /Demo:|portfolio demo|prototype|sample data|simulated/i, h);
    assert.equal($(".demo-btn"), null, h);
  }
});

test("a live job page has no Hunter panel", async () => {
  await visit("#/live/a1");
  assert.match(text(), /Figma/);
  assert.doesNotMatch(text(), /Hiring contacts · Hunter|Find verified emails/);
  assert.equal($('[data-a="livehunter"]'), null);
});

test("Fit rules offer no Add title chip that only toasts", async () => {
  await visit("#/profile/fit");
  assert.equal($('[data-a="addtitle"]'), null);
});

test("compose offers Copy and a real LinkedIn link, has no AI edit or Send, and records nothing as sent", async () => {
  await visit("#/live/a1");
  await click($('[data-a="people"]'));
  await click($('[data-a="addpstart"]'));
  const name = $('[data-a="addpname"]'); name.value = "Pat Doe"; name.dispatchEvent(new window.Event("input", { bubbles: true }));
  await click($('[data-a="addperson"]'));
  await click($$('[data-a="msg"]').find((b) => b.closest(".person")?.textContent.includes("Pat Doe")));
  assert.match(location.hash, /^#\/message\//);
  assert.match(text(), /SeekFolio can’t send messages yet\. Copy it and send it from your own email or LinkedIn\./);
  assert.equal($('[data-a="askai"]'), null, "no AI edit button");
  assert.equal($('[data-a="csend"]'), null, "no Send or Schedule");
  assert.equal($('[data-a="cli"]'), null, "no pretend LinkedIn open");
  const before = saved().messages.length;
  await click($('[data-a="ccopy"]'));
  assert.equal(copied.length, 1);
  assert.match(copied[0], /Pat|Figma/);
  assert.match(text(), /Copied\. Paste it into your own email or LinkedIn/);
  const li = $('a[href^="https://www.linkedin.com/"][rel="noopener noreferrer"][target="_blank"]');
  assert.ok(li, "a real LinkedIn link that opens in a new tab");
  assert.equal(saved().messages.length, before, "nothing is recorded as sent");
});

test("copy without a clipboard says to copy by hand", async () => {
  Object.defineProperty(window.navigator, "clipboard", { value: undefined, configurable: true });
  await click($('[data-a="ccopy"]'));
  assert.match(text(), /Couldn’t copy here\. Select the text and copy it yourself\./);
});

test("the cover letter says it is a template and has no AI edit button", async () => {
  await visit("#/live/a1");
  await visit("#/cover");
  assert.match(text(), /This letter starts from a fixed template, not from your resume\./);
  assert.equal($('[data-a="askai"]'), null);
});
