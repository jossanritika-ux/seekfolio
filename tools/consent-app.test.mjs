// An existing account (confirmed fit rules, no consent records) in the real app.js under jsdom: the update notice
// blocks the page until the Terms and Privacy Notice are accepted, the resume needs its own tick before the first
// upload, a long resume says it was cut, deleting the resume withdraws its consent, and Settings lists the consents.
// Run with: node --test tools/consent-app.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { deflateRawSync } from "node:zlib";
import { openApp, server, standardServer, json, $, $$, click, tick, settle, sent, calls } from "./account-harness.mjs";

const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
const u16 = (n) => { const b = Buffer.alloc(2); b.writeUInt16LE(n); return b; };
function docx(paragraphs) {
  const xml = `<?xml version="1.0"?><w:document xmlns:w="x"><w:body>${paragraphs.map((t) => `<w:p><w:r><w:t xml:space="preserve">${t}</w:t></w:r></w:p>`).join("")}</w:body></w:document>`;
  const raw = Buffer.from(xml), body = deflateRawSync(raw), nm = Buffer.from("word/document.xml");
  const local = Buffer.concat([u32(0x04034b50), u16(20), u16(0), u16(8), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), nm, body]);
  const central = Buffer.concat([u32(0x02014b50), u16(20), u16(20), u16(0), u16(8), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), u16(0), u16(0), u16(0), u32(0), u32(0), nm]);
  return Buffer.concat([local, central, u32(0x06054b50), u16(0), u16(0), u16(1), u16(1), u32(central.length), u32(local.length), u16(0)]);
}
const SHORT = docx(["Ritika Jossan", "Product Designer", "Seattle, WA", "8 years of design experience", "Skills: Figma · Prototyping", "Designed onboarding flows at Outline Systems"]);
const LONG = docx(["Ritika Jossan", "Product Designer", ...Array.from({ length: 450 }, (_, i) => `Shipped project number ${i} for a customer`)]);
const upload = async (file, name = "cv.docx") => {
  const input = $('input[data-a="resumefile"]');
  const bytes = file.buffer.slice(file.byteOffset, file.byteOffset + file.length);
  Object.defineProperty(input, "files", { value: [{ name, size: bytes.byteLength, arrayBuffer: async () => bytes }], configurable: true });
  input.dispatchEvent(new window.Event("change", { bubbles: true }));
  await settle(); await tick(1300);
};

const consents = {};
openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": () => json(200, { profile: { name: "Ann Lee" }, resume: null, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [], consents: { ...consents } }),
  "PUT /api/me/state/consent/terms": (init) => { consents.terms = { policyVersion: JSON.parse(init.body).policyVersion, grantedAt: new Date().toISOString(), withdrawnAt: null }; return json(204, null); },
  "PUT /api/me/state/consent/resume_storage": (init) => { consents.resume_storage = { policyVersion: JSON.parse(init.body).policyVersion, grantedAt: new Date().toISOString(), withdrawnAt: null }; return json(204, null); },
  "DELETE /api/me/state/resume": () => json(204, null),
});
await import("../seekfolio-site/app.js");
await settle();

const dialog = () => $('[role="dialog"][aria-labelledby="terms-notice-title"]');
const accept = () => $('[data-a="noticeaccept"]');

test("an account with no consent record sees the update notice, with both boxes, and cannot dismiss it", async () => {
  assert.ok(dialog(), "the notice is showing");
  assert.match(dialog().textContent, /We updated our Privacy Notice and Terms\. Your resume text is now stored on your account if you add one\. Review and accept to keep using SeekFolio\./);
  assert.deepEqual($$('[data-a="noticeage"], [data-a="noticeterms"]').map((b) => b.textContent.trim()), ["I am 18 or older", "I agree to the Terms and have read the Privacy Notice"]);
  assert.deepEqual([...dialog().querySelectorAll("a")].map((a) => a.getAttribute("href")), ["/privacy.html", "/terms.html"]);
  assert.equal(accept().disabled, true);
  document.dispatchEvent(new window.KeyboardEvent("keydown", { key: "Escape", bubbles: true })); await settle();
  assert.ok(dialog(), "Escape does not close it");
  await click($(".scrim"));
  assert.ok(dialog(), "a click outside does not close it");
  assert.ok(dialog().querySelector('[data-a="signout"]') && dialog().querySelector('[data-a="acctdelask"]'), "signing out and deleting stay possible");
  assert.equal(sent("PUT", "/api/me/state/consent/terms").length, 0, "nothing is recorded by showing it");
});

test("Accept stays off until both boxes are ticked, then records the Terms at the current version", async () => {
  await click($('[data-a="noticeterms"]'));
  assert.equal(accept().disabled, true, "the Terms box alone is not enough");
  await click($('[data-a="noticeage"]'));
  assert.equal(accept().disabled, false);
  await click(accept());
  assert.deepEqual(sent("PUT", "/api/me/state/consent/terms").map((c) => JSON.parse(c.body)), [{ policyVersion: "2026-12-27" }]);
  assert.equal(dialog(), null, "the notice is gone");
});

test("Settings lists the consents: Terms accepted with a date, resume storage off", async () => {
  location.hash = "#/profile/settings"; await settle();
  const text = $("main").textContent;
  assert.match(text, /Your consents/);
  assert.match(text, /Terms and Privacy NoticeAccepted on \d{4}-\d{2}-\d{2}/);
  assert.match(text, /Resume storageOff/);
  assert.match(text, /Deleting your resume also withdraws your consent to store it\./);
});

test("the first resume upload needs its own unticked box; nothing can be uploaded before it is ticked", async () => {
  assert.equal($('input[data-a="resumefile"]'), null, "no file chooser yet");
  const box = $('[data-a="resumetick"]');
  assert.equal(box.getAttribute("aria-checked"), "false");
  assert.equal(box.textContent.trim(), "Store the text of my resume on my account so it is here when I sign in and so SeekFolio can tailor it. I can delete it any time in Settings.");
  assert.equal([...$("main").querySelectorAll("button[disabled]")].some((b) => /Upload resume/.test(b.textContent)), true);
  await click(box);
  assert.ok($('input[data-a="resumefile"]'), "ticked: the chooser appears");
});

test("the resume consent is recorded first, then the resume is saved", async () => {
  calls.length = 0;
  await upload(SHORT);
  const order = calls.filter((c) => c.method === "PUT" && c.path.startsWith("/api/me/state/")).map((c) => c.path);
  assert.ok(order.indexOf("/api/me/state/consent/resume_storage") >= 0, "consent sent");
  assert.ok(order.indexOf("/api/me/state/resume") > order.indexOf("/api/me/state/consent/resume_storage"), "resume after consent");
  assert.deepEqual(sent("PUT", "/api/me/state/consent/resume_storage").map((c) => JSON.parse(c.body)), [{ policyVersion: "2026-12-27" }]);
  assert.match($("main").textContent, /Resume storageOn since \d{4}-\d{2}-\d{2}/);
  assert.equal($('[data-a="resumetick"]'), null, "no box once the consent stands");
  assert.equal($("main").textContent.includes("only the first part was saved"), false, "a short resume says nothing about cutting");
});

test("a resume longer than 400 lines is saved cut, and the page says so", async () => {
  calls.length = 0;
  await upload(LONG, "long.docx");
  const body = JSON.parse(sent("PUT", "/api/me/state/resume").at(-1).body);
  assert.equal(body.lines.length, 400);
  assert.match($("main").textContent, /Your resume was long, so only the first part was saved\./);
  assert.equal(sent("PUT", "/api/me/state/consent/resume_storage").length, 0, "the consent is not asked or sent again");
});

test("Delete resume says it also withdraws the consent, and the box is needed again afterwards", async () => {
  await click($('[data-a="resumedelask"]'));
  assert.match($('[role="dialog"]').textContent, /Deleting your resume also withdraws your consent to store it\./);
  calls.length = 0;
  await click($('[data-a="resumedelete"]'));
  assert.equal(sent("DELETE", "/api/me/state/resume").length, 1);
  assert.match($("main").textContent, /Resume storageOff/);
  assert.equal($("main").textContent.includes("only the first part was saved"), false, "the cut notice goes with the resume");
  assert.ok($('[data-a="resumetick"]'), "a new upload asks again");
  assert.equal($('input[data-a="resumefile"]'), null);
});
