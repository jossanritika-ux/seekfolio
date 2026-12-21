// Unit tests for the login panel's play-once sequence (seekfolio-site/hero-narrative.js).
// Run with: node --test tools/hero-narrative.test.mjs
//
// Pure module, no browser globals, so it imports directly like portal-sim.test.mjs.
import { test } from "node:test";
import assert from "node:assert/strict";

import {
  PHASES,
  createNarrative,
  isDone,
  isFast,
  isJumping,
  isRelaxed,
  nominalRunSeconds,
  stepNarrative,
} from "../seekfolio-site/hero-narrative.js";

// Drives the machine on a synthetic clock, modelling a tank that absorbs each admitted
// bubble `travel` seconds later. Records actions and every phase change.
function run(n, { seconds, dt = 1 / 60, travel = 2 }) {
  const log = { admits: 0, phases: [n.phase], admitPhases: [] };
  let bodies = 0;
  const pending = [];
  for (let t = 0; t < seconds; t += dt) {
    while (pending.length && pending[0] <= t) {
      pending.shift();
      bodies--;
    }
    const out = stepNarrative(n, dt, { bodies });
    for (let i = 0; i < out.admit; i++) {
      bodies++;
      pending.push(t + travel);
      log.admits++;
      log.admitPhases.push(out.phase);
    }
    if (out.entered) log.phases.push(out.entered);
  }
  log.bodies = bodies;
  return log;
}

test("a fresh narrative starts on the slow beat with nothing else true", () => {
  const n = createNarrative();
  assert.equal(n.phase, "slow");
  assert.equal(isFast(n), false);
  assert.equal(isJumping(n), false);
  assert.equal(isRelaxed(n), false);
  assert.equal(isDone(n), false);
  assert.deepEqual(PHASES, ["slow", "fast", "clearing", "jump", "settle", "held"]);
});

test("the six beats run in order, exactly once, and stop", () => {
  const n = createNarrative();
  const log = run(n, { seconds: 30 });
  assert.deepEqual(log.phases, ["slow", "fast", "clearing", "jump", "settle", "held"]);
  assert.equal(n.phase, "held");
});

test("held is terminal: it never restarts and admits nothing more", () => {
  const n = createNarrative();
  run(n, { seconds: 20 });
  assert.equal(isDone(n), true);
  let admits = 0;
  for (let i = 0; i < 3000; i++) admits += stepNarrative(n, 1 / 60, { bodies: 0 }).admit; // 50s more
  assert.equal(admits, 0, "nothing may be released after the hold");
  assert.equal(n.phase, "held", "the sequence must not loop");
});

test("every job is released, and only during the slow beat", () => {
  const n = createNarrative({ jobs: 5 });
  const log = run(n, { seconds: 30 });
  assert.equal(log.admits, 5);
  assert.deepEqual([...new Set(log.admitPhases)], ["slow"], "the fast beat adds no new bodies");
});

test("the fast beat is scenery only: no bodies are admitted while it runs", () => {
  const n = createNarrative({ jobs: 1, feedGap: 0.1, fast: 2.2 });
  stepNarrative(n, 0.2, { bodies: 0 }); // releases the one job, enters fast
  assert.equal(n.phase, "fast");
  let admits = 0, elapsed = 0;
  while (isFast(n) && elapsed < 5) {
    admits += stepNarrative(n, 1 / 60, { bodies: 1 }).admit;
    elapsed += 1 / 60;
  }
  assert.equal(admits, 0);
  assert.ok(elapsed >= 2.2 && elapsed < 2.3, `fast should last ~2.2s, took ${elapsed.toFixed(2)}s`);
});

test("the tank must genuinely empty before the figure jumps", () => {
  const n = createNarrative({ jobs: 1, feedGap: 0.1, fast: 0.2 });
  stepNarrative(n, 0.2, { bodies: 1 });
  while (isFast(n)) stepNarrative(n, 1 / 60, { bodies: 1 });
  assert.equal(n.phase, "clearing");
  for (let i = 0; i < 600; i++) stepNarrative(n, 1 / 60, { bodies: 1 }); // 10s with one stuck
  assert.equal(n.phase, "clearing", "a bubble still in the tank must hold the story");
  assert.equal(isJumping(n), false, "the figure must not jump over a non-empty tank");
  stepNarrative(n, 1 / 60, { bodies: 0 });
  assert.equal(n.phase, "jump");
});

test("jump comes before settle, and the figure is not relaxed mid-jump", () => {
  const n = createNarrative();
  const order = [];
  for (let t = 0; t < 30; t += 1 / 60) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    const tag = isJumping(n) ? "jump" : isRelaxed(n) ? "relaxed" : null;
    if (tag && order[order.length - 1] !== tag) order.push(tag);
  }
  assert.deepEqual(order, ["jump", "relaxed"], "jump first, relax second");
});

test("isJumping and isRelaxed are never true at the same time", () => {
  const n = createNarrative();
  for (let t = 0; t < 30; t += 1 / 60) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    assert.ok(!(isJumping(n) && isRelaxed(n)), `both true in phase ${n.phase}`);
  }
});

test("the relaxed pose is held once reached, so the final frame never reverts", () => {
  const n = createNarrative();
  run(n, { seconds: 20 });
  for (let i = 0; i < 1200; i++) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    assert.equal(isRelaxed(n), true);
  }
});

test("the slow beat honours its cadence and catches up after a long frame", () => {
  const n = createNarrative({ jobs: 5, feedGap: 0.5 });
  const out = stepNarrative(n, 2.6, { bodies: 0 });
  assert.equal(out.admit, 5, `a long frame should release what it owes, got ${out.admit}`);
  assert.equal(n.phase, "fast");
});

test("a zero or negative dt advances nothing", () => {
  const n = createNarrative();
  const out = stepNarrative(n, -5, { bodies: 0 });
  assert.equal(out.admit, 0);
  assert.equal(n.t, 0);
  assert.equal(n.phase, "slow");
});

test("nominalRunSeconds reports an unhurried but not glacial run", () => {
  const s = nominalRunSeconds(createNarrative());
  assert.ok(s > 4 && s < 12, `expected a few seconds, got ${s.toFixed(1)}s`);
});
