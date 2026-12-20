// Unit tests for the portal prototype's pure logic (seekfolio-site/portal-sim.js).
// Run with: node --test tools/portal-sim.test.mjs
//
// Like bubbles-physics.test.mjs this needs no jsdom: the module touches no browser globals.
import { test } from "node:test";
import assert from "node:assert/strict";

import {
  absorbed,
  apertureHalf,
  createFeed,
  createOffer,
  createPortal,
  diagramBands,
  dueCount,
  entryPoint,
  funnelForce,
  groupJobs,
  offerLabel,
  pickKind,
  setFeedRate,
  stepOffers,
} from "../seekfolio-site/portal-sim.js";

// The engine itself, to prove the portal composes with it without being forked.
import { FIXED_DT, addBody, createWorld, step } from "../seekfolio-site/bubbles-physics.js";

const portal = () => createPortal({ y: 0, width: 300, centerX: 400, reach: 200 });

test("funnelForce: a bubble far below the portal feels nothing", () => {
  const p = portal();
  assert.deepEqual(funnelForce({ x: 100, y: 500, r: 20 }, p), { ax: 0, ay: 0 });
  assert.deepEqual(funnelForce({ x: 100, y: p.reach, r: 20 }, p), { ax: 0, ay: 0 });
});

test("funnelForce: a bubble off to the side is pulled toward the mouth", () => {
  const p = portal();
  const left = funnelForce({ x: 80, y: 20, r: 20 }, p);
  const right = funnelForce({ x: 720, y: 20, r: 20 }, p);
  assert.ok(left.ax > 0, `a bubble left of centre is pulled right: ax=${left.ax}`);
  assert.ok(right.ax < 0, `a bubble right of centre is pulled left: ax=${right.ax}`);
  assert.ok(Math.abs(left.ax) - Math.abs(right.ax) < 1e-9, "the pull is symmetric");
  assert.ok(left.ay < 0, "and lifted into the portal");
});

test("funnelForce: a bubble already lined up with the mouth is lifted, not shoved sideways", () => {
  const p = portal();
  const f = funnelForce({ x: p.centerX, y: 10, r: 20 }, p);
  assert.equal(f.ax, 0);
  assert.ok(f.ay < 0);
});

test("funnelForce: suction is strongest at the portal and fades with depth", () => {
  const p = portal();
  const near = funnelForce({ x: 80, y: 0, r: 20 }, p);
  const far = funnelForce({ x: 80, y: 150, r: 20 }, p);
  assert.ok(Math.abs(near.ax) > Math.abs(far.ax), "closer means a stronger pull");
  assert.ok(Math.abs(near.ay) > Math.abs(far.ay), "closer means a stronger lift");
});

test("absorbed: only a bubble lined up with the aperture and past the line is eaten", () => {
  const p = portal();
  assert.equal(absorbed({ x: 400, y: 10, r: 20 }, p), true, "crossed the line in the mouth");
  assert.equal(absorbed({ x: 400, y: 40, r: 20 }, p), false, "still below the line");
  assert.equal(absorbed({ x: 100, y: 10, r: 20 }, p), false, "at the top but outside the mouth");
  // Exactly on the rim counts, so a bubble can never stall on the boundary.
  assert.equal(absorbed({ x: 400 + apertureHalf(p), y: 0, r: 20 }, p), true);
  assert.equal(absorbed({ x: 400 + apertureHalf(p) + 0.1, y: 0, r: 20 }, p), false);
});

test("feed: a fractional rate is carried across frames instead of being rounded away", () => {
  const feed = createFeed(2.5);
  let total = 0;
  for (let i = 0; i < 40; i++) total += dueCount(feed, 0.1); // 4 seconds
  assert.equal(total, 10, `2.5/s for 4s should emit 10, got ${total}`);
});

test("feed: a frame shorter than one interval emits nothing but banks the time", () => {
  const feed = createFeed(1);
  assert.equal(dueCount(feed, 0.4), 0);
  assert.equal(dueCount(feed, 0.4), 0);
  assert.equal(dueCount(feed, 0.4), 1); // 1.2s banked
});

test("feed: a rate of zero emits nothing and banks nothing", () => {
  const feed = setFeedRate(createFeed(3), 0);
  assert.equal(dueCount(feed, 10), 0);
  assert.equal(feed.carry, 0, "a paused feed must not store up a burst");
  setFeedRate(feed, 2);
  assert.equal(dueCount(feed, 1), 2, "and resumes cleanly");
});

test("feed: setFeedRate refuses a negative rate", () => {
  assert.equal(setFeedRate(createFeed(1), -5).rate, 0);
});

test("entryPoint: jobs enter below the floor, spread across the aperture", () => {
  const p = portal();
  const height = 500, r = 18;
  for (const u of [0, 0.5, 1]) {
    const e = entryPoint(p, height, r, 0.8, () => u);
    assert.ok(e.y > height, `entry must start off-screen below the floor: y=${e.y}`);
    assert.ok(Math.abs(e.x - p.centerX) <= apertureHalf(p) * 0.8 + 1e-9, `x=${e.x} outside the stream`);
  }
});

test("stepOffers: offers rise, fade, and are dropped when spent", () => {
  const offers = [createOffer({ id: "a", y: 100 }), createOffer({ id: "b", y: 100 })];
  const kept = stepOffers(offers, 0.5, { speed: 50, life: 3 });
  assert.equal(kept.length, 2);
  assert.equal(kept[0].y, 75, "rose by speed * dt");
  assert.ok(kept[0].opacity < 1 && kept[0].opacity > 0, `opacity=${kept[0].opacity}`);

  let live = [createOffer({ id: "c", y: 100 })];
  for (let i = 0; i < 7; i++) live = stepOffers(live, 0.5, { speed: 50, life: 3 });
  assert.deepEqual(live, [], "an offer past its life is removed");
});

test("stepOffers: opacity never goes negative", () => {
  const o = createOffer({ id: "d", y: 10 });
  stepOffers([o], 10, { life: 1 });
  assert.ok(o.opacity >= 0, `opacity=${o.opacity}`);
});

test("offerLabel: reads as 'Offer · Title · Company', skipping what is missing", () => {
  assert.equal(
    offerLabel(createOffer({ id: "e", kind: "Offer", title: "Senior Product Designer", company: "Figma" })),
    "Offer · Senior Product Designer · Figma",
  );
  assert.equal(offerLabel(createOffer({ id: "f", kind: "Interview", company: "Stripe" })), "Interview · Stripe");
});

test("pickKind: returns a known kind for every point of the distribution", () => {
  for (const u of [0, 0.3, 0.5, 0.83, 0.999]) {
    assert.ok(["Interview", "Screen", "Offer"].includes(pickKind(() => u)), `u=${u} gave ${pickKind(() => u)}`);
  }
});

test("groupJobs: counts the last 7 days per company and keeps real titles", () => {
  const now = Date.parse("2026-12-20T12:00:00Z");
  const iso = (hoursAgo) => new Date(now - hoursAgo * 3600_000).toISOString();
  const rows = groupJobs([
    { company: "Figma", title: "Senior Product Designer", posted: iso(2), logoDomain: "figma.com" },
    { company: "Figma", title: "Design Engineer", posted: iso(20), logoDomain: "figma.com" },
    { company: "Figma", title: "Senior Product Designer", posted: iso(30) }, // duplicate title
    { company: "Stripe", title: "Backend Engineer", posted: iso(5), logoDomain: "stripe.com" },
    { company: "Old Corp", title: "Anything", posted: iso(24 * 30) }, // outside the window
    { company: "", title: "No company", posted: iso(1) }, // skipped
    { company: "Future Co", title: "Time traveller", posted: iso(-48) }, // future, skipped
    { company: "Broken", title: "Bad date", posted: "not-a-date" }, // skipped
  ], { now });

  assert.deepEqual(rows.map((r) => [r.company, r.count]), [["Figma", 3], ["Stripe", 1]]);
  assert.deepEqual(rows[0].titles, ["Senior Product Designer", "Design Engineer"], "titles de-duplicate");
  assert.equal(rows[0].domain, "figma.com", "the first domain seen wins");
  assert.deepEqual(groupJobs([], { now }), []);
});

test("groupJobs: sorted by count descending and capped by limit", () => {
  const now = Date.now();
  const jobs = [];
  for (let c = 0; c < 5; c++) for (let i = 0; i <= c; i++) jobs.push({ company: `C${c}`, title: `T${i}`, posted: new Date(now - 3600_000).toISOString() });
  const rows = groupJobs(jobs, { now, limit: 3 });
  assert.deepEqual(rows.map((r) => r.company), ["C4", "C3", "C2"]);
});

test("diagramBands: reduced-motion bands cover the container top to bottom with no gaps", () => {
  const bands = diagramBands();
  assert.equal(bands[0].from, 0);
  assert.equal(bands[bands.length - 1].to, 1);
  for (let i = 1; i < bands.length; i++) assert.equal(bands[i].from, bands[i - 1].to, "bands must not gap or overlap");
  for (const b of bands) assert.ok(b.label && b.key, "every band is labelled");
});

test("the portal composes with the unmodified engine: a rising bubble is funnelled in and absorbed", () => {
  const world = createWorld({ width: 800, height: 520, buoyancy: 150, gravity: 30 });
  const p = createPortal({ y: 0, width: 300, centerX: 400, reach: 220 });
  // Starts in a bottom corner, deliberately not lined up with the mouth.
  const body = addBody(world, { id: "j", r: 20, x: 60, y: 480, vy: -120 });
  let eaten = false;
  for (let i = 0; i < 2000 && !eaten; i++) {
    const f = funnelForce(body, p);
    body.vx += f.ax * FIXED_DT;
    body.vy += f.ay * FIXED_DT;
    step(world, FIXED_DT);
    if (absorbed(body, p)) eaten = true;
  }
  assert.ok(eaten, `the bubble should reach the portal; ended at x=${body.x.toFixed(1)} y=${body.y.toFixed(1)}`);
});
