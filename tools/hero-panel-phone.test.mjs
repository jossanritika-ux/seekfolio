// The sign-in page's rising bubbles on a phone: there the panel sits below the fold, so the rise area gets a fixed
// band instead of the (zero or negative) distance to the fold. The loop and the video pause while the hero is off
// screen or the tab is hidden, and reduced motion still animates nothing. Runs the real startHeroPanel in jsdom with
// the viewport, the layout boxes and IntersectionObserver mocked. Run with: node --test tools/hero-panel-phone.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";

const MARKUP = `<div class="hero-stage" data-stage><div class="hero-panel"><div class="hero-frame"><video data-panel-video></video></div></div>
  <div class="hero-rise" data-rise><div data-goo></div><div data-bubbles></div></div></div><p data-hero-live></p>`;

// One page: `width` x `height` viewport, the panel's bottom edge at `panelBottom`. Returns the page handles.
function page({ width, height, panelBottom, reduced = false }) {
  const dom = new JSDOM(`<!doctype html><html><body>${MARKUP}</body></html>`, { pretendToBeVisual: true });
  const { window } = dom, doc = window.document;
  Object.defineProperty(window, "innerWidth", { value: width, configurable: true });
  Object.defineProperty(window, "innerHeight", { value: height, configurable: true });
  const rise = doc.querySelector("[data-rise]");
  doc.querySelector(".hero-panel").getBoundingClientRect = () => ({ top: panelBottom - 300, bottom: panelBottom, width: width - 32, height: 300 });
  rise.getBoundingClientRect = () => ({ width: width - 32, height: parseFloat(rise.style.height) || 0 });
  const video = doc.querySelector("video"), played = [];
  video.play = () => { played.push("play"); return Promise.resolve(); };
  video.pause = () => played.push("pause");
  const frames = new Map(); let next = 1;
  const observers = [];
  Object.assign(globalThis, {
    window, document: doc,
    matchMedia: () => ({ matches: reduced, addEventListener() {} }),
    requestAnimationFrame: (f) => { frames.set(next, f); return next++; },
    cancelAnimationFrame: (id) => frames.delete(id),
    IntersectionObserver: class { constructor(cb) { this.cb = cb; observers.push(this); } observe(el) { this.el = el; } },
  });
  const see = (isIntersecting) => observers.forEach((o) => o.cb([{ target: o.el, isIntersecting }]));
  const hide = (hidden) => { Object.defineProperty(doc, "hidden", { value: hidden, configurable: true }); doc.dispatchEvent(new window.Event("visibilitychange")); };
  return { window, doc, rise, frames, played, see, hide, observers };
}

const { startHeroPanel, PHONE } = await (async () => { page({ width: 1440, height: 1000, panelBottom: 700 }); return import("../seekfolio-site/hero-panel.js"); })();

test("at 390x844 with the panel below the fold, the rise area is the fixed phone band", () => {
  const p = page({ width: 390, height: 844, panelBottom: 1300 });
  const hero = startHeroPanel();
  assert.ok(hero, "the animation runs");
  assert.equal(PHONE.rise, 180);
  assert.equal(p.rise.style.height, "180px");
  assert.equal(hero.state.world.height, 180 + 110, "the world is the band plus the off-screen lead-in");
  hero.stop();
});

test("on a desktop the rise area is still the measured distance to the fold", () => {
  const p = page({ width: 1440, height: 1000, panelBottom: 724 });
  const hero = startHeroPanel();
  assert.equal(p.rise.style.height, "276px");
  hero.stop();
});

test("phone bubbles are smaller than desktop ones", () => {
  const sizes = (width, panelBottom) => {
    const p = page({ width, height: 844, panelBottom });
    const hero = startHeroPanel();
    for (let t = 16, i = 0; i < 120; i++, t += 16) { const [id, f] = [...p.frames][0] || []; if (!f) break; p.frames.delete(id); f(t); }
    const d = [...p.doc.querySelectorAll(".hero-bubble")].map((b) => parseFloat(b.style.width));
    hero.stop();
    return d;
  };
  const phone = sizes(390, 1300), desk = sizes(1440, 600);
  assert.ok(phone.length && desk.length, "bubbles were released");
  assert.ok(Math.max(...phone) <= 27 * 2 * PHONE.scale + 1e-9, `phone diameters ${phone}`);
  assert.ok(Math.max(...phone) < Math.max(...desk), `phone ${phone} desk ${desk}`);
  assert.ok(phone.length <= PHONE.maxAir, `at most ${PHONE.maxAir} in the air on a phone, saw ${phone.length}`);
});

test("the loop and the video pause while the hero is off screen, and resume when it is back", () => {
  const p = page({ width: 390, height: 844, panelBottom: 1300 });
  const hero = startHeroPanel();
  assert.ok(hero.state.raf, "running");
  p.see(false);
  assert.equal(hero.state.raf, 0, "no frame scheduled off screen");
  assert.equal(p.frames.size, 0);
  assert.equal(p.played.at(-1), "pause");
  p.see(true);
  assert.ok(hero.state.raf, "running again");
  assert.equal(p.played.at(-1), "play");
  hero.stop();
});

test("a hidden tab pauses too, and showing it again while off screen does not resume", () => {
  const p = page({ width: 390, height: 844, panelBottom: 1300 });
  const hero = startHeroPanel();
  p.hide(true);
  assert.equal(hero.state.raf, 0);
  p.see(false);
  p.hide(false);
  assert.equal(hero.state.raf, 0, "still off screen");
  p.see(true);
  assert.ok(hero.state.raf);
  hero.stop();
});

test("reduced motion still returns null and animates nothing", () => {
  const p = page({ width: 390, height: 844, panelBottom: 1300, reduced: true });
  assert.equal(startHeroPanel(), null);
  assert.equal(p.frames.size, 0);
  assert.equal(p.rise.style.height, "");
  assert.equal(p.doc.querySelector("[data-stage]").classList.contains("animate"), false);
  assert.equal(p.observers.length, 0);
});
