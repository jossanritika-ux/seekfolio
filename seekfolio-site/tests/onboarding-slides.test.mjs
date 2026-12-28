// The onboarding panel content (onboarding-slides.js): one slide per step, rendered as an <aside> with a full
// slide and a compact card whose disclosure is closed. Run with: node --test seekfolio-site/tests/onboarding-slides.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { SLIDES, SLIDE_STEPS, renderSlide } from "../onboarding-slides.js";

const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);

test("there is a slide for each of the six steps", () => {
  assert.deepEqual(SLIDE_STEPS, ["welcome", "resume", "check", "rules", "finding", "ready"]);
  for (const s of SLIDE_STEPS) assert.ok(SLIDES[s].headline && SLIDES[s].text(true) && SLIDES[s].text(false), s);
});

test("only the check and rules steps list fields", () => {
  assert.deepEqual(SLIDE_STEPS.filter((s) => SLIDES[s].fields), ["check", "rules"]);
});

test("each slide renders an aside with its headline, a closed disclosure and six hidden dots", () => {
  for (const step of SLIDE_STEPS) {
    const h = renderSlide({ step, real: true, esc });
    assert.match(h, /^<aside class="onb-panel" aria-label="How this step works">/);
    assert.equal(h.split(`<h2 class="onb-slide-h">${esc(SLIDES[step].headline)}</h2>`).length, 3, step);
    assert.match(h, /<details class="onb-more"><summary>How this works<\/summary>/);
    assert.doesNotMatch(h, /<details[^>]*\sopen/);
    assert.equal((h.match(/<span class="(on)?"><\/span>/g) || []).length, 6);
    assert.match(h, /class="onb-dots" aria-hidden="true"/);
    assert.doesNotMatch(h, /style=|<script|\son\w+=/);
  }
});

test("the resume slide tells a signed-in account the text is stored encrypted only if it agrees, and the demo that it stays in the browser", () => {
  assert.match(SLIDES.resume.text(true), /If you agree, the text is saved to your account, encrypted/);
  assert.match(SLIDES.resume.text(false), /stays in this browser/);
  assert.doesNotMatch(SLIDES.resume.text(false), /account/);
});

test("the fade class is added only when asked", () => {
  assert.match(renderSlide({ step: "rules", esc, fade: true }), /class="onb-slide fade"/);
  assert.match(renderSlide({ step: "rules", esc }), /class="onb-slide"/);
});

test("an unknown step renders nothing", () => assert.equal(renderSlide({ step: "nope", esc }), ""));
