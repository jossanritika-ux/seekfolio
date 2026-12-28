// The onboarding "how this step works" panel and the signed-in "You're set" step: the real app.js in jsdom, signed
// in as an account with confirmed rules and one live posting. Each step has an <aside> panel after the form (so
// focus starts in the form) with the step's headline, field list and a closed "How this works" disclosure; the
// ready step shows live postings, not the sample ones, and makes no Gmail promise.
// Run with: node --test tools/onboarding-panel.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { openApp, server, standardServer, json, $, $$, settle } from "./account-harness.mjs";
import { SLIDES } from "../seekfolio-site/onboarding-slides.js";

openApp({ legacy: { blank: true } });
server.handle = standardServer({
  "GET /api/me/state": json(200, { profile: { name: "Ann Lee", skills: ["Figma"] }, resume: null, fitRules: { version: 1, confirmed: true }, saved: [], applications: [] }),
});
await import("../seekfolio-site/app.js");
await settle();

const STEPS = { welcome: "#/welcome", resume: "#/onb/resume", check: "#/onb/check", rules: "#/onb/rules", ready: "#/onb/ready" };

for (const [step, hash] of Object.entries(STEPS)) {
  test(`${step}: the panel is a labelled aside after the form, with its headline and fields`, async () => {
    location.hash = hash; await settle();
    const aside = $(".onb aside.onb-panel");
    assert.ok(aside, "panel rendered");
    assert.equal(aside.getAttribute("aria-label"), "How this step works");
    assert.equal($(".onb-slide").dataset.slide, step);
    assert.equal($(".onb-full .onb-slide-h").textContent, SLIDES[step].headline);
    // The form (main) comes before the panel, so the first focusable thing after the header is in the form.
    const main = $(".onb main");
    assert.ok(main.compareDocumentPosition(aside) & window.Node.DOCUMENT_POSITION_FOLLOWING);
    const focusable = $$(".onb a[href], .onb button, .onb input, .onb summary").filter((el) => !el.closest(".onb-head"));
    assert.ok(main.contains(focusable[0]), "focus starts in the form");
    // Narrow screens: a closed disclosure holds the text and fields.
    const d = $(".onb-compact details.onb-more");
    assert.ok(d); assert.equal(d.open, false); assert.equal(d.querySelector("summary").textContent, "How this works");
    const want = (SLIDES[step].fields || []).map(([k]) => k);
    assert.deepEqual($$(".onb-full .onb-fields dt").map((e) => e.textContent), want);
    assert.deepEqual([...d.querySelectorAll("dt")].map((e) => e.textContent), want);
    assert.equal($$(".onb-dots span").length, 6);
    assert.equal($(".onb-dots").getAttribute("aria-hidden"), "true");
    assert.equal($(".onb-art").getAttribute("aria-hidden"), "true");
  });
}

test("the panel adds no script, no style attribute and no inline handler", async () => {
  for (const hash of Object.values(STEPS)) {
    location.hash = hash; await settle();
    assert.equal($$(".onb-panel script, .onb-panel [style]").length, 0, hash);
    assert.equal($$(".onb-panel *").some((el) => [...el.attributes].some((a) => a.name.startsWith("on"))), false, hash);
  }
});

test("rules: the field list covers every rule on the form, and the card shows ✓ ✓ ? ✗ ✓", async () => {
  location.hash = "#/onb/rules"; await settle();
  const dts = $$(".onb-full .onb-fields dt").map((e) => e.textContent);
  for (const k of ["Job titles", "Level", "Experience", "Location", "Country, state and city", "Work setup", "Salary floor", "Work authorization", "Must-have skills"]) assert.ok(dts.includes(k), k);
  assert.deepEqual($$(".onb-art-mark").map((e) => e.textContent), ["✓", "✓", "?", "✗", "✓"]);
});

test("ready, signed in: live postings, no sample companies and no Gmail promise", async () => {
  location.hash = "#/onb/ready"; await settle();
  const t = $(".onb main").textContent;
  assert.doesNotMatch(t, /Kestrel|Tidepool/);
  assert.doesNotMatch(t, /Gmail/);
  assert.doesNotMatch(t, /fit your 5 rules/);
  assert.match(t, /Figma/);
  assert.match(t, /Your top posting so far, sorted by how many of your rules fit\./);
  assert.match(t, /You approve every resume change\./);
  assert.match(t, /SeekFolio never submits for you\./);
  assert.ok($('.onb main [data-a="liveopen"][data-v="a1"]'));
});
