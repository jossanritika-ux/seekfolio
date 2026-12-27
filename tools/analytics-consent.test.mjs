// The analytics consent gate: seekfolio-site/analytics.js. Microsoft Clarity must not load, set a
// cookie or reach the network until the visitor presses "Allow", and must never load if they press
// "No thanks". Run with: node --test tools/analytics-consent.test.mjs
//
// analytics.js self-initialises on import, so the import below is the first assertion: with the
// placeholder project id it must touch nothing, and with a real one it may only ask. The remaining tests drive the
// exported startAnalytics() with a real-looking id, which is what the owner pasting the real id in
// will turn into.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { JSDOM } from "jsdom";

const ID = "ab1cd2ef3g";
const PLACEHOLDER = "REPLACE_WITH_CLARITY_PROJECT_ID";

// One jsdom per test, installed as the globals analytics.js reads. Storage is a plain Map-backed
// stand-in so a write is visible to the test even though jsdom's own localStorage would also work.
let writes;
function freshPage() {
  const dom = new JSDOM("<!doctype html><html><head></head><body><main></main></body></html>", { url: "https://seekfolio.org/" });
  writes = new Map();
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  globalThis.localStorage = {
    getItem: (k) => (writes.has(k) ? writes.get(k) : null),
    setItem: (k, v) => writes.set(k, String(v)),
    removeItem: (k) => writes.delete(k),
  };
  return dom;
}

// Installed before the import so the module's own self-init runs against a real DOM — if the
// placeholder guard were missing, the banner would appear here and the first test would catch it.
freshPage();
const selfInitWrites = writes;
const selfInitDoc = document;
const { startAnalytics, CLARITY_PROJECT_ID, CONSENT_KEY, GRANTED, REFUSED } =
  await import("../seekfolio-site/analytics.js");

const banner = (doc = document) => doc.getElementById("consent-banner");
const tags = (doc = document) => [...doc.querySelectorAll("script")];
const press = (choice) => banner().querySelector(`[data-consent="${choice}"]`).click();

// The owner pastes the real project id into analytics.js (docs/deployment/analytics-setup.md), so this
// must accept that value as well as the placeholder — asserting the placeholder alone would turn the
// documented next step into a failing build. It still rejects a half-finished edit: a Clarity id is a
// short lowercase alphanumeric string, so whitespace, a URL, or the whole snippet pasted by mistake fail.
test("the shipped project id is either the placeholder or a plausible Clarity id", () => {
  assert.ok(
    CLARITY_PROJECT_ID === PLACEHOLDER || /^[a-z0-9]{8,15}$/.test(CLARITY_PROJECT_ID),
    `not a usable Clarity project id: ${JSON.stringify(CLARITY_PROJECT_ID)}`,
  );
  assert.equal(CONSENT_KEY, "seekfolio-analytics-consent");
});

test("importing the module loads nothing, and the placeholder id stays completely quiet", () => {
  assert.equal(!!banner(selfInitDoc), CLARITY_PROJECT_ID !== PLACEHOLDER, "a real id asks; the placeholder does not");
  assert.deepEqual([...selfInitWrites.keys()], [], "no storage write on import");
  assert.deepEqual(tags(selfInitDoc), [], "no script element on import");
  // And calling it again explicitly with the placeholder is just as quiet.
  freshPage();
  assert.equal(startAnalytics(PLACEHOLDER), "off");
  assert.equal(banner(), null);
  assert.deepEqual([...writes.keys()], []);
  assert.deepEqual(tags(), []);
});

test("with a real id and no stored choice, the banner asks and Clarity stays unloaded", () => {
  freshPage();
  assert.equal(startAnalytics(ID), "asked");
  const b = banner();
  assert.ok(b, "the banner is rendered");
  assert.deepEqual(tags(), [], "nothing is loaded while the question is open");
  assert.deepEqual([...writes.keys()], [], "an unanswered question is not a stored choice");

  // Accessible: a landmark with a name, and two real buttons that the keyboard can reach.
  assert.equal(b.getAttribute("role"), "region");
  assert.equal(b.getAttribute("aria-label"), "Cookie choice");
  const buttons = [...b.querySelectorAll("[data-consent]")];
  assert.deepEqual(buttons.map((x) => x.tagName), ["BUTTON", "BUTTON"]);
  assert.deepEqual(buttons.map((x) => x.type), ["button", "button"]);
  assert.deepEqual(buttons.map((x) => x.dataset.consent).sort(), [GRANTED, REFUSED]);
  assert.ok(!b.hasAttribute("tabindex"), "the banner itself is not a focus stop or a trap");
  assert.equal(document.activeElement, document.body, "focus is not stolen from the page");
});

test("allow loads the tag from clarity.ms, persists the grant and dismisses the banner", () => {
  freshPage();
  startAnalytics(ID);
  press(GRANTED);
  assert.equal(banner(), null, "the banner is dismissed");
  assert.equal(writes.get(CONSENT_KEY), GRANTED);
  const [tag, ...rest] = tags();
  assert.deepEqual(rest, [], "exactly one script element");
  assert.equal(tag.src, `https://www.clarity.ms/tag/${ID}`);
  assert.equal(tag.async, true, "the tag must not block the page");
  assert.ok(!tag.textContent, "loaded by src, never by an inline snippet (script-src has no 'unsafe-inline')");
});

test("allow creates the queue Microsoft's tag expects, before the tag can run", () => {
  freshPage();
  startAnalytics(ID);
  assert.equal(window.clarity, undefined, "nothing of Clarity's exists before consent");
  press(GRANTED);
  assert.equal(typeof window.clarity, "function");
  window.clarity("event", "x");
  assert.deepEqual([...window.clarity.q.at(-1)], ["event", "x"], "calls are queued until the script arrives");
});

test("a stored grant loads the tag straight away, with no banner, and only once", () => {
  freshPage();
  writes.set(CONSENT_KEY, GRANTED);
  assert.equal(startAnalytics(ID), GRANTED);
  assert.equal(banner(), null, "an answered question is not asked again");
  assert.equal(tags().length, 1);
  startAnalytics(ID);
  assert.equal(tags().length, 1, "a second init does not add a second tag");
});

test("decline loads nothing, persists the refusal, and never asks again", () => {
  freshPage();
  startAnalytics(ID);
  press(REFUSED);
  assert.equal(banner(), null);
  assert.equal(writes.get(CONSENT_KEY), REFUSED);
  assert.deepEqual(tags(), [], "no script element after a refusal");

  // Second init in the same browser: the choice is remembered, so neither banner nor tag appears.
  assert.equal(startAnalytics(ID), REFUSED);
  assert.equal(banner(), null, "the banner does not reappear");
  assert.deepEqual(tags(), []);
});

test("a refusal stored by an earlier visit never results in a script element", () => {
  freshPage();
  writes.set(CONSENT_KEY, REFUSED);
  assert.equal(startAnalytics(ID), REFUSED);
  assert.equal(banner(), null);
  assert.deepEqual(tags(), []);
});

test("a failed tag load leaves the page exactly as it was", () => {
  freshPage();
  startAnalytics(ID);
  press(GRANTED);
  const tag = tags()[0];
  tag.dispatchEvent(new window.Event("error"));
  assert.deepEqual(tags(), [], "the dead element is removed");
  assert.equal(document.body.querySelector("main").innerHTML, "", "the page is untouched");
});

test("storage that throws does not break the page: the banner still works, the choice is just lost", () => {
  freshPage();
  globalThis.localStorage = {
    getItem() { throw new Error("storage disabled"); },
    setItem() { throw new Error("storage disabled"); },
    removeItem() { throw new Error("storage disabled"); },
  };
  assert.equal(startAnalytics(ID), "asked");
  press(GRANTED);
  assert.equal(tags().length, 1, "consent is honoured even when it cannot be remembered");
});

test("the banner is only added once even if the page initialises twice", () => {
  freshPage();
  startAnalytics(ID);
  startAnalytics(ID);
  assert.equal(document.querySelectorAll("#consent-banner").length, 1);
});

test("the three page entry points import the module, and no page adds a script tag for it", () => {
  const read = (f) => readFileSync(new URL(`../seekfolio-site/${f}`, import.meta.url), "utf8");
  for (const f of ["app.js", "login.js", "company.js"]) assert.match(read(f), /import "\.\/analytics\.js";/, f);
  for (const f of ["index.html", "login.html", "company.html"]) assert.doesNotMatch(read(f), /<script[^>]*analytics\.js/, f);
  // login.html's first module script must stay login.js (tools/login-page.test.mjs pins this too).
  assert.match(read("login.html"), /<script type="module" src="login\.js">/);
});

test("the sign-in email field is marked for masking", () => {
  const html = readFileSync(new URL("../seekfolio-site/login.html", import.meta.url), "utf8");
  const doc = new JSDOM(html).window.document;
  assert.equal(doc.getElementById("email").getAttribute("data-clarity-mask"), "true");
  assert.equal(doc.getElementById("email-form").getAttribute("data-clarity-mask"), "true");
});

// Global Privacy Control: a browser that sends it has opted out, so the banner is not shown and Clarity is
// never loaded, even when an earlier visit stored "Allow". Nothing is written, so a stored choice survives
// the signal being switched off again.
const withGpc = (value) => Object.defineProperty(window.navigator, "globalPrivacyControl", { value, configurable: true });

test("GPC on: no banner, no script and no stored choice", () => {
  freshPage();
  withGpc(true);
  assert.equal(startAnalytics(ID), REFUSED);
  assert.equal(banner(), null);
  assert.deepEqual(tags(), []);
  assert.deepEqual([...writes.keys()], [], "the signal is not turned into a stored choice");
  assert.equal(window.clarity, undefined);
});

test("GPC on wins over an earlier Allow, and leaves that choice stored", () => {
  freshPage();
  writes.set(CONSENT_KEY, GRANTED);
  withGpc(true);
  assert.equal(startAnalytics(ID), REFUSED);
  assert.deepEqual(tags(), [], "Clarity is not loaded");
  assert.equal(banner(), null);
  assert.equal(writes.get(CONSENT_KEY), GRANTED, "not overwritten");

  // The signal is off on a later visit: the stored Allow applies again.
  freshPage();
  writes.set(CONSENT_KEY, GRANTED);
  withGpc(false);
  assert.equal(startAnalytics(ID), GRANTED);
  assert.equal(tags().length, 1);
});

test("GPC off or absent: the banner asks exactly as before", () => {
  for (const value of [false, undefined]) {
    freshPage();
    if (value !== undefined) withGpc(value);
    assert.equal(startAnalytics(ID), "asked");
    assert.ok(banner());
    assert.deepEqual(tags(), []);
  }
});

test("GPC only counts when it is exactly true", () => {
  for (const value of ["true", 1, "1"]) {
    freshPage();
    withGpc(value);
    assert.equal(startAnalytics(ID), "asked", String(value));
  }
});

test("GPC does not make the placeholder id any less quiet", () => {
  freshPage();
  withGpc(true);
  assert.equal(startAnalytics(PLACEHOLDER), "off");
});
