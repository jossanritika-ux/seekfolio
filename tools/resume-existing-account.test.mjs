// An account that finished onboarding before resume upload existed: confirmed fit rules, no stored resume. The real
// app.js in jsdom: Settings offers an upload, the Tailor page and a job's Tailor action ask for a resume instead of
// tailoring against nothing, and an upload fills only empty details and is pushed. Run with: node --test tools/resume-existing-account.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { deflateRawSync } from "node:zlib";
import { openApp, server, standardServer, json, $, $$, tick, settle, sent } from "./account-harness.mjs";

const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
const u16 = (n) => { const b = Buffer.alloc(2); b.writeUInt16LE(n); return b; };
function docx(paragraphs) {
  const xml = `<?xml version="1.0"?><w:document xmlns:w="x"><w:body>${paragraphs.map((t) => `<w:p><w:r><w:t xml:space="preserve">${t}</w:t></w:r></w:p>`).join("")}</w:body></w:document>`;
  const raw = Buffer.from(xml), body = deflateRawSync(raw), nm = Buffer.from("word/document.xml");
  const local = Buffer.concat([u32(0x04034b50), u16(20), u16(0), u16(8), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), nm, body]);
  const central = Buffer.concat([u32(0x02014b50), u16(20), u16(20), u16(0), u16(8), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), u16(0), u16(0), u16(0), u32(0), u32(0), nm]);
  return Buffer.concat([local, central, u32(0x06054b50), u16(0), u16(0), u16(1), u16(1), u32(central.length), u32(local.length), u16(0)]);
}
const FILE = docx(["Ritika Jossan", "Product Designer", "Seattle, WA", "8 years of design experience", "Skills: Figma · Prototyping", "Designed onboarding flows at Outline Systems"]);
const upload = async (name = "cv.docx") => {
  const input = $('input[data-a="resumefile"]');
  const bytes = FILE.buffer.slice(FILE.byteOffset, FILE.byteOffset + FILE.length);
  Object.defineProperty(input, "files", { value: [{ name, size: bytes.byteLength, arrayBuffer: async () => bytes }], configurable: true });
  input.dispatchEvent(new window.Event("change", { bubbles: true }));
  await settle(); await tick(1300);
};

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Ann Lee", skills: ["Figma"] }, resume: null, fitRules: { version: 1, confirmed: true, level: "Senior" }, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

test("nothing is pushed on load and the account is not sent back to onboarding", () => {
  assert.ok(!location.hash.includes("onb") && !location.hash.includes("welcome"));
  assert.equal(sent("PUT", "/api/me/state/resume").length + sent("PUT", "/api/me/state/profile").length, 0);
});

test("the Tailor page asks for a resume with an upload button", async () => {
  location.hash = "#/tailor"; await settle();
  assert.match($("main").textContent, /Add your resume to tailor it for this job/);
  assert.ok($('input[data-a="resumefile"]'));
  assert.equal($$('[data-a="accept"]').length, 0, "no canned changes");
});

test("a job's Tailor action asks for a resume too", async () => {
  location.hash = "#/live/a1"; await settle(); await tick(100);
  assert.match($("main").textContent, /Add your resume to tailor it for this job/);
  assert.equal($$('[data-a="nav"][data-v="tailor"]').length, 0, "no Tailor resume button");
  assert.ok($('input[data-a="resumefile"]'));
});

test("Settings shows the empty state and Upload resume, and no Replace or Delete", async () => {
  location.hash = "#/profile/settings"; await settle();
  assert.match($("main").textContent, /You have not added a resume yet\./);
  assert.ok($('input[data-a="resumefile"]'));
  assert.match($("main").textContent, /Upload resume/);
  assert.equal($('[data-a="resumedelask"]'), null);
  assert.ok(!/Replace/.test($("main").textContent));
});

test("an upload is pushed, keeps the details the account already has and fills the empty ones", async () => {
  await upload();
  const resume = sent("PUT", "/api/me/state/resume");
  assert.equal(resume.length, 1);
  const body = JSON.parse(resume[0].body);
  assert.equal(body.fileName, "cv.docx"); assert.ok(body.lines.includes("Product Designer"));
  const profile = JSON.parse(sent("PUT", "/api/me/state/profile")[0].body);
  assert.equal(profile.name, "Ann Lee", "not overwritten");
  assert.equal(profile.title, "Product Designer", "an empty field is filled");
  assert.ok(profile.skills[0] === "Figma" && profile.skills.filter((s) => s === "Figma").length === 1, "existing skills kept, no duplicate");
  assert.match($("main").textContent, /cv\.docx · 6 lines/);
  assert.ok($('[data-a="resumedelask"]'), "Delete appears once a resume exists");
  assert.equal(JSON.parse(localStorage.getItem("seekfolio-prototype-v2")).onb.resumeLines, null, "lines are not kept in this browser");
});
