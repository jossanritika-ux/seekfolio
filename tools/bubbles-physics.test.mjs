// Unit tests for the circle engine behind the bubbles prototype
// (seekfolio-site/bubbles-physics.js). Run with: node --test tools/bubbles-physics.test.mjs
//
// The module is pure and touches no browser globals, so unlike pay-format.test.mjs it needs
// no jsdom shims — it imports directly, the way country-filter.test.mjs imports job-fields.js.
import { test } from "node:test";
import assert from "node:assert/strict";

import {
  FIXED_DT,
  MAX_ACCUM,
  addBody,
  advance,
  applyImpulse,
  createWorld,
  maxOverlap,
  outsideWalls,
  radiusFor,
  reducedMotionLayout,
  step,
} from "../seekfolio-site/bubbles-physics.js";

// Deterministic placement: Math.random() is only used for jitter we do not want in tests.
function fill(world, n, r = 22) {
  for (let i = 0; i < n; i++) {
    addBody(world, {
      id: `b${i}`,
      company: `Co ${i}`,
      count: i,
      r,
      x: ((i * 37) % 11) * (world.width / 11) + r,
      y: ((i * 53) % 7) * (world.height / 7) + r,
      phase: i,
    });
  }
  return world;
}

test("settling: no two bodies overlap once the pile has come to rest", () => {
  const world = fill(createWorld({ width: 640, height: 420 }), 40);
  for (let i = 0; i < 1200; i++) step(world, FIXED_DT);
  assert.ok(maxOverlap(world) < 0.5, `max overlap was ${maxOverlap(world).toFixed(3)}px`);
});

test("settling: bodies that start exactly on top of each other separate", () => {
  const world = createWorld({ width: 300, height: 300 });
  for (let i = 0; i < 6; i++) addBody(world, { id: `s${i}`, r: 20, x: 150, y: 150, phase: i });
  for (let i = 0; i < 600; i++) step(world, FIXED_DT);
  assert.ok(maxOverlap(world) < 0.5, `max overlap was ${maxOverlap(world).toFixed(3)}px`);
});

test("containment: every body stays inside the walls, even after a violent impulse", () => {
  const world = fill(createWorld({ width: 500, height: 360 }), 30);
  for (const b of world.bodies) applyImpulse(b, (b.count % 2 ? 1 : -1) * 4000, 3000);
  for (let i = 0; i < 900; i++) step(world, FIXED_DT);
  assert.deepEqual(outsideWalls(world).map((b) => b.id), []);
});

test("collision: a head-on hit reverses both bodies and loses energy to restitution", () => {
  const world = createWorld({ width: 400, height: 400, buoyancy: 0, gravity: 0, damping: 0, restitution: 0.7 });
  const left = addBody(world, { id: "left", r: 20, x: 150, y: 200, vx: 100, vy: 0 });
  const right = addBody(world, { id: "right", r: 20, x: 190, y: 200, vx: -100, vy: 0 });
  step(world, FIXED_DT);
  assert.ok(left.vx < 0, `left should bounce back, vx=${left.vx}`);
  assert.ok(right.vx > 0, `right should bounce back, vx=${right.vx}`);
  // Equal masses, symmetric hit: each leaves at restitution * the speed it came in with.
  assert.ok(Math.abs(left.vx) < 100 && Math.abs(left.vx) > 50, `left vx=${left.vx}`);
  assert.ok(Math.abs(Math.abs(left.vx) - Math.abs(right.vx)) < 1e-6, "symmetric hit stays symmetric");
});

test("collision: a moving body transfers momentum in its own direction of travel", () => {
  const world = createWorld({ width: 400, height: 400, buoyancy: 0, gravity: 0, damping: 0 });
  const hitter = addBody(world, { id: "hitter", r: 20, x: 100, y: 200, vx: 200, vy: 0 });
  const target = addBody(world, { id: "target", r: 20, x: 139, y: 200, vx: 0, vy: 0 });
  const before = hitter.vx * hitter.mass + target.vx * target.mass;
  step(world, FIXED_DT);
  assert.ok(target.vx > 0, `target should be pushed to the right, vx=${target.vx}`);
  assert.ok(hitter.vx < 200, `hitter should slow down, vx=${hitter.vx}`);
  const after = hitter.vx * hitter.mass + target.vx * target.mass;
  assert.ok(Math.abs(after - before) < 1e-6, `momentum should be conserved: ${before} -> ${after}`);
});

test("pointer repulsion pushes a bubble away from the cursor", () => {
  const world = createWorld({ width: 400, height: 400, buoyancy: 0, gravity: 0, damping: 0 });
  const b = addBody(world, { id: "p", r: 20, x: 250, y: 200 });
  world.pointer = { x: 200, y: 200, active: true };
  step(world, FIXED_DT);
  assert.ok(b.vx > 0, `should be pushed right, away from the pointer: vx=${b.vx}`);
});

test("accumulator: a long pause is clamped instead of replaying every lost step", () => {
  const world = fill(createWorld({ width: 400, height: 400 }), 5);
  const steps = advance(world, 30_000, FIXED_DT);
  assert.ok(steps <= Math.ceil(MAX_ACCUM / FIXED_DT), `ran ${steps} catch-up steps`);
  assert.ok(steps > 0, "a long frame should still advance the sim");
  assert.ok(world.accumulator < FIXED_DT, "leftover time stays below one step");
});

test("accumulator: a frame shorter than one step banks time rather than integrating it", () => {
  const world = fill(createWorld({ width: 400, height: 400 }), 3);
  assert.equal(advance(world, 2, FIXED_DT), 0);
  assert.ok(world.accumulator > 0);
  assert.equal(advance(world, 7, FIXED_DT), 1); // 9ms banked crosses one 8.33ms step
});

test("radiusFor: more new jobs means a bigger bubble, clamped at both ends", () => {
  assert.equal(radiusFor(0, { min: 18, max: 46, maxCount: 20 }), 18);
  assert.ok(radiusFor(5) < radiusFor(12));
  assert.ok(radiusFor(12) < radiusFor(20));
  assert.equal(radiusFor(20, { min: 18, max: 46, maxCount: 20 }), 46);
  assert.equal(radiusFor(500, { min: 18, max: 46, maxCount: 20 }), 46, "one huge company cannot dominate");
});

test("reduced-motion layout: a tidy grid that fits inside the container", () => {
  const bodies = Array.from({ length: 37 }, (_, i) => ({ id: `r${i}`, company: `Co ${i}`, count: i, state: "idle" }));
  const width = 720, height = 420;
  const cells = reducedMotionLayout(bodies, width, height);
  assert.equal(cells.length, bodies.length);
  for (const c of cells) {
    assert.ok(c.r > 0, "a cell needs a drawable radius");
    assert.ok(c.x - c.r >= -1e-9 && c.x + c.r <= width + 1e-9, `x out of bounds: ${c.x} ± ${c.r}`);
    assert.ok(c.y - c.r >= -1e-9 && c.y + c.r <= height + 1e-9, `y out of bounds: ${c.y} ± ${c.r}`);
  }
  const unique = new Set(cells.map((c) => `${c.x},${c.y}`));
  assert.equal(unique.size, cells.length, "no two bubbles share a grid slot");
  assert.deepEqual(reducedMotionLayout([], width, height), []);
});

test("reduced-motion layout: a single bubble and a very flat container still fit", () => {
  for (const [n, w, h] of [[1, 300, 200], [80, 300, 120], [12, 120, 900]]) {
    const bodies = Array.from({ length: n }, (_, i) => ({ id: `x${i}` }));
    for (const c of reducedMotionLayout(bodies, w, h)) {
      assert.ok(c.x - c.r >= -1e-9 && c.x + c.r <= w + 1e-9, `n=${n} x=${c.x} r=${c.r}`);
      assert.ok(c.y - c.r >= -1e-9 && c.y + c.r <= h + 1e-9, `n=${n} y=${c.y} r=${c.r}`);
    }
  }
});

// Budget, not a frame-rate claim: this measures one machine's per-step cost with no
// rendering at all. It is set loose enough not to flake on a loaded CI box.
test("performance: 80 bodies step well inside the frame budget", () => {
  const world = fill(createWorld({ width: 900, height: 560 }), 80, 26);
  world.pointer = { x: 450, y: 280, active: true };
  for (let i = 0; i < 200; i++) step(world, FIXED_DT); // warm up and let the pile form
  const steps = 1000;
  const t0 = process.hrtime.bigint();
  for (let i = 0; i < steps; i++) step(world, FIXED_DT);
  const perStep = Number(process.hrtime.bigint() - t0) / 1e6 / steps;
  assert.ok(perStep < 2, `${perStep.toFixed(3)}ms per step with 80 bodies`);
  assert.equal(outsideWalls(world).length, 0, "80 bodies still stay in the box");
});
