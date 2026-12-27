// Tests for the public legal pages (accounts Task 14): tools/build-legal.mjs, the generated
// seekfolio-site/{privacy,terms,cookies,takedown,subprocessors}.html, the footer and the login consent line.
// Run with: node --test tools/legal-pages.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { JSDOM } from "jsdom";
import { PAGES, buildAll, convert, publishProblems } from "./build-legal.mjs";
import { LEGAL_LINKS, footerHtml } from "../seekfolio-site/site-footer.js";

const site = (f) => new URL(`../seekfolio-site/${f}`, import.meta.url);
const read = (f) => readFileSync(site(f), "utf8");
const cspOf = (html) => html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]*)"/)?.[1];
const pageFiles = Object.values(PAGES);

test("the build is deterministic and the committed pages equal a fresh build", () => {
  const fresh = buildAll();
  assert.deepEqual(buildAll(), fresh);
  assert.deepEqual(Object.keys(fresh).sort(), pageFiles.sort());
  for (const [file, html] of Object.entries(fresh)) assert.equal(read(file), html, `${file} is stale: run make legal`);
});

test("every page carries exactly the CSP of index.html", () => {
  const csp = cspOf(read("index.html"));
  assert.ok(csp);
  for (const f of pageFiles) assert.equal(cspOf(read(f)), csp, f);
});

test("every internal link and asset in every page resolves to an existing file", () => {
  for (const f of pageFiles) {
    const doc = new JSDOM(read(f)).window.document;
    for (const el of doc.querySelectorAll("[href], [src]")) {
      const url = el.getAttribute("href") ?? el.getAttribute("src");
      if (/^(https?:|mailto:|#)/.test(url)) continue;
      const path = url.split("#")[0].replace(/^\//, "");
      assert.ok(existsSync(site(path)), `${f}: ${url} does not exist`);
    }
  }
});

test("pages are finished — no draft banner, no placeholder left — and carry a back link and the footer row", () => {
  for (const f of pageFiles) {
    const doc = new JSDOM(read(f)).window.document;
    assert.ok(!/DRAFT/.test(doc.body.textContent), `${f} is no longer a draft`);
    assert.equal(doc.querySelector("mark"), null, `${f} has no unfilled placeholder`);
    assert.equal(doc.querySelector("h1").textContent.length > 0, true);
    assert.ok(doc.querySelector('a.logo[href="/"]'));
    assert.ok(doc.querySelector('a.legal-back[href="/"]'));
    const links = [...doc.querySelectorAll("footer.site-footer a")].map((a) => a.textContent);
    assert.deepEqual(links, ["Terms", "Privacy", "Cookies", "Takedown", "Subprocessors", "Contact"]);
  }
});

test("links between documents become page URLs, and links to unpublished documents become plain text", () => {
  assert.match(read("terms.html"), /<a href="\/privacy\.html">Privacy Notice<\/a>/);
  const privacy = new JSDOM(read("privacy.html")).window.document;
  assert.ok(!privacy.querySelector('a[href$=".md"]'), "no page links to a markdown file");
  // A published document keeps its link; an unpublished one keeps its words and loses the link, so a
  // reader never meets a 404. The pages no longer reference an unpublished document, so this is checked
  // on the converter directly.
  const html = convert("See [Subprocessors](subprocessors.md) and the [Data retention schedule](data-retention-schedule.md).\n");
  assert.match(html, /<a href="\/subprocessors\.html">Subprocessors<\/a>/);
  assert.ok(!html.includes("data-retention-schedule"), "an unpublished document is not linked");
  assert.match(html, /Data retention schedule/, "but its words survive");
});

test("the converter escapes markup, handles tables, lists, quotes and placeholders", () => {
  const html = convert("# T <script>alert(1)</script>\n\nA **b** *i* `c<d>` [x](javascript:alert(1)) [ok](https://e.com?a=1&b=2)\n\n| A | B |\n| --- | --- |\n| 1 | <img src=x> |\n\n1. one\n   more\n2. two\n\n- a\n- b\n\n> quote [DATE]\n");
  assert.ok(!html.includes("<script>") && !html.includes("<img"));
  assert.match(html, /&lt;script&gt;/);
  assert.ok(!html.includes("javascript:"), "unsafe link targets are dropped");
  assert.match(html, /<a href="https:\/\/e\.com\?a=1&amp;b=2">ok<\/a>/);
  assert.match(html, /<strong>b<\/strong> <em>i<\/em> <code>c&lt;d&gt;<\/code>/);
  assert.match(html, /<table>.*<th scope="col">A<\/th>.*<td>1<\/td><td>&lt;img src=x&gt;<\/td>/s);
  assert.match(html, /<ol><li>one more<\/li><li>two<\/li><\/ol>/);
  assert.match(html, /<ul><li>a<\/li><li>b<\/li><\/ul>/);
  assert.match(html, /<blockquote><p>quote <mark>\[DATE\]<\/mark><\/p><\/blockquote>/);
});

test("legal-publish-check passes on the finished pages and still catches a placeholder or a draft", () => {
  assert.deepEqual(publishProblems(buildAll()), [], "the committed pages are publishable");
  assert.ok(publishProblems({ "x.html": "<p><mark>[DATE]</mark></p>" }).some((p) => /PLACEHOLDER/.test(p)));
  assert.ok(publishProblems({ "x.html": '<p><a href="mailto:[CONTACT]">Contact</a></p>' }).some((p) => /PLACEHOLDER/.test(p)));
  assert.ok(publishProblems({ "x.html": "<p>DRAFT for legal review</p>" }).some((p) => /DRAFT/.test(p)));
});

test("the login page has two separate unticked boxes: 18 or older, and the Terms and Privacy Notice with links", () => {
  const doc = new JSDOM(read("login.html")).window.document;
  const boxes = [...doc.querySelectorAll("#auth-consent input[type=checkbox]")];
  assert.deepEqual(boxes.map((b) => b.id), ["age-ok", "terms-ok"]);
  assert.ok(boxes.every((b) => !b.checked && !b.hasAttribute("checked")), "both start unticked");
  assert.equal(doc.querySelector('label[for="age-ok"]').textContent.trim(), "I am 18 or older");
  const label = doc.querySelector('label[for="terms-ok"]');
  assert.equal(label.textContent.trim(), "I agree to the Terms and have read the Privacy Notice");
  assert.deepEqual([...label.querySelectorAll("a")].map((a) => a.getAttribute("href")), ["/terms.html", "/privacy.html"]);
});

test("the footer has the five document links and is rendered on the app pages", () => {
  const doc = new JSDOM(footerHtml()).window.document;
  assert.deepEqual([...doc.querySelectorAll("a")].map((a) => a.getAttribute("href")).slice(0, 5),
    pageFiles.length === 5 ? ["/terms.html", "/privacy.html", "/cookies.html", "/takedown.html", "/subprocessors.html"] : []);
  assert.equal(LEGAL_LINKS.length, 6);
  for (const js of ["app.js", "company.js"]) assert.match(read(js), /footerHtml\(\)/, js);
  for (const html of ["index.html", "company.html"]) assert.match(read(html), /href="legal\.css"/, html);
});
