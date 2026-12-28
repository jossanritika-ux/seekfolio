// The "Source n" links under a Hunter contact (seekfolio-site/live.js).
//
// Hunter's answer is a third party's JSON, and its `sources[]` URLs used to be rendered straight into an
// href with nothing but HTML escaping. Escaping stops a URL breaking out of the attribute; it does not stop
// `javascript:` or `data:` running when the link is clicked. The apply link has required ^https?: all along,
// and the source links now do the same. Hunter is off in production, so this is defence in depth.
// Run with: node --test tools/hunter-source-link.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const { window } = new JSDOM("<!doctype html><html><body></body></html>");
globalThis.document = window.document;
globalThis.DOMParser = window.DOMParser;
globalThis.matchMedia = () => ({ matches: true });
globalThis.requestAnimationFrame = () => 0;

const { httpUrl, sourceLinks } = await import("../seekfolio-site/live.js");

// The app's own escaper, as app.js passes it in.
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const hrefs = (html) => {
  const box = window.document.createElement("div");
  box.innerHTML = html;
  return [...box.querySelectorAll("a")].map((a) => a.getAttribute("href"));
};

test("httpUrl(): only an http(s) URL passes", () => {
  for (const ok of ["https://example.com/a", "http://example.com", "HTTPS://EXAMPLE.COM/x", "https://x.y/?a=b#c"]) {
    assert.equal(httpUrl(ok), true, ok);
  }
  for (const no of ["javascript:alert(1)", "JaVaScRiPt:alert(1)", "data:text/html,<script>x</script>",
    "vbscript:x", "file:///etc/passwd", "//example.com", "/relative", "example.com", "", " https://example.com",
    null, undefined, 42, {}]) {
    assert.equal(httpUrl(no), false, String(no));
  }
});

test("a javascript: source is not rendered as a link at all", () => {
  const html = sourceLinks(esc, ["javascript:alert(document.cookie)", "https://example.com/proof"]);
  assert.deepEqual(hrefs(html), ["https://example.com/proof"]);
  assert.equal(/javascript:/i.test(html), false, "the scheme does not reach the markup");
});

test("http(s) sources are kept, escaped, and numbered from one", () => {
  const html = sourceLinks(esc, ["https://example.com/a?x=1&y=2", "http://example.org/\"b"]);
  assert.deepEqual(hrefs(html), ["https://example.com/a?x=1&y=2", 'http://example.org/"b']);
  assert.match(html, /Source 1 ↗/);
  assert.match(html, /Source 2 ↗/);
  assert.match(html, /rel="noopener noreferrer"/);
});

test("a missing or odd sources list renders nothing and does not throw", () => {
  for (const sources of [undefined, null, [], "https://example.com", {}, [null, 7, "data:x"]]) {
    assert.equal(sourceLinks(esc, sources), "");
  }
});
