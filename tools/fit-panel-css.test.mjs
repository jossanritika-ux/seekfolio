// On a two-column job page the "Does this job fit you?" card fills the screen below its sticky top, ends clear of
// the assistant button, scrolls its rules inside and keeps the resume footer pinned; one-column screens keep the
// natural stacked layout. Reads styles.css. Run with: node --test tools/fit-panel-css.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const CSS = readFileSync(new URL("../seekfolio-site/styles.css", import.meta.url), "utf8");
// The body of every @media block whose query is exactly `q` (blocks here hold plain rules, one level deep).
const blocks = (q) => {
  const out = [];
  for (let i = CSS.indexOf(`@media ${q} {`); i !== -1; i = CSS.indexOf(`@media ${q} {`, i + 1)) {
    let depth = 0, j = CSS.indexOf("{", i);
    const start = j + 1;
    for (; j < CSS.length; j++) { if (CSS[j] === "{") depth++; else if (CSS[j] === "}" && --depth === 0) break; }
    out.push(CSS.slice(start, j));
  }
  return out.join("\n");
};
const rule = (css, sel) => (css.match(new RegExp(`${sel.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\s*\\{([^}]*)\\}`)) || [])[1] || "";

const wide = blocks("(min-width: 1101px)");
const narrow = blocks("(max-width: 1100px)");
const fab = rule(CSS, ".asst-fab");

test("the fit card's height fills the screen below its sticky top and stays clear of the assistant button", () => {
  assert.match(rule(wide, ".job-two .side-fit"), /height:\s*calc\(100vh - var\(--fit-top\) - var\(--fit-clear\)\)/);
  const clear = +rule(wide, ".job-two .side-fit").match(/--fit-clear:\s*(\d+)px/)[1];
  const h = +fab.match(/height:\s*(\d+)px/)[1], b = +fab.match(/bottom:\s*(\d+)px/)[1];
  assert.ok(clear >= h + b + 16, `clearance ${clear}px must cover the button (${h}px + ${b}px) plus 16px`);
  assert.match(rule(wide, "html:not(.hdr-off) .job-two .side-fit"), /--fit-top:\s*80px/, "matches the sticky top under the header");
});

test("the rules scroll inside the card with a visible focus ring, and the footer is pinned", () => {
  assert.match(rule(wide, ".job-two .side-fit .side-scroll"), /overflow-y:\s*auto/);
  assert.match(rule(wide, ".job-two .side-fit .side-scroll:focus-visible"), /outline:\s*2px solid/);
  assert.match(rule(wide, ".job-two .side-fit .side-foot"), /flex:\s*none;\s*margin-top:\s*auto/);
});

test("a short screen falls back to the natural height", () => {
  assert.match(rule(blocks("(min-width: 1101px) and (max-height: 560px)"), ".job-two .side-fit"), /height:\s*auto/);
});

test("the one-column layout has none of it", () => {
  assert.match(rule(narrow, ".job-two .side-fit"), /position:\s*static;\s*height:\s*auto !important/);
  assert.doesNotMatch(narrow, /calc\(100vh - var\(--fit-top\)|--fit-clear|margin-top:\s*auto/);
  assert.doesNotMatch(blocks("(max-width: 800px)"), /--fit-|side-fit[^{]*\{[^}]*calc\(100vh/);
});
