// Unit tests for the login panel's five-beat sequence (seekfolio-site/hero-narrative.js).
// Run with: node --test tools/hero-narrative.test.mjs
//
// Pure module, no browser globals, so it imports directly like portal-sim.test.mjs.
import { test } from "node:test";
import assert from "node:assert/strict";

import {
  PHASES,
  createNarrative,
  isRelaxed,
  nominalCycleSeconds,
  offersAllowed,
  stepNarrative,
} from "../seekfolio-site/hero-narrative.js";

// Drives the machine on a synthetic clock, modelling a tank that drains `drainAfter` seconds
// after the last job is admitted. Records every action and phase change.
function run(n, { seconds, dt = 1 / 60, drainRate = 0.25 }) {
  const log = { admits: 0, emits: 0, phases: [n.phase], emitPhases: [], bodiesAtEmit: [] };
  let bodies = 0;
  const pending = [];
  for (let t = 0; t < seconds; t += dt) {
    // Bubbles admitted earlier get absorbed after a travel time.
    while (pending.length && pending[0] <= t) {
      pending.shift();
      bodies--;
    }
    const out = stepNarrative(n, dt, { bodies });
    for (let i = 0; i < out.admit; i++) {
      bodies++;
      pending.push(t + 1 / drainRate);
      log.admits++;
    }
    if (out.emit) {
      log.emits += out.emit;
      log.emitPhases.push(out.phase);
      log.bodiesAtEmit.push(bodies);
    }
    if (out.entered) log.phases.push(out.entered);
  }
  log.bodies = bodies;
  return log;
}

test("a fresh narrative starts on the feeding beat", () => {
  const n = createNarrative();
  assert.equal(n.phase, "feeding");
  assert.equal(isRelaxed(n), false);
  assert.equal(offersAllowed(n), false);
  assert.deepEqual(PHASES, ["feeding", "clearing", "thinking", "emitting", "relaxing"]);
});

test("the five beats run in order, once, with loop off", () => {
  const n = createNarrative({ loop: false });
  const log = run(n, { seconds: 30 });
  assert.deepEqual(log.phases, ["feeding", "clearing", "thinking", "emitting", "relaxing"]);
  assert.equal(n.phase, "relaxing", "with loop off the story holds on its payoff");
  assert.equal(n.cycles, 0);
});

test("every job is admitted, and exactly the configured number of offers emitted", () => {
  const n = createNarrative({ jobs: 7, offers: 3, loop: false });
  const log = run(n, { seconds: 30 });
  assert.equal(log.admits, 7);
  assert.equal(log.emits, 3);
});

test("the tank genuinely empties before the pause: no offer is emitted while bubbles remain", () => {
  const n = createNarrative({ loop: false });
  const log = run(n, { seconds: 30 });
  assert.ok(log.emits > 0, "something must come out");
  assert.deepEqual([...new Set(log.emitPhases)], ["emitting"], "offers only on the emitting beat");
  assert.deepEqual(log.bodiesAtEmit.filter((b) => b !== 0), [], "no offer may appear with bubbles still in the tank");
});

test("clearing waits indefinitely while a bubble is still in the tank", () => {
  const n = createNarrative({ jobs: 1, feedGap: 0.1, loop: false });
  stepNarrative(n, 0.2, { bodies: 0 }); // admits the one job, moves to clearing
  assert.equal(n.phase, "clearing");
  for (let i = 0; i < 600; i++) stepNarrative(n, 1 / 60, { bodies: 1 }); // 10s with one stuck
  assert.equal(n.phase, "clearing", "a stuck bubble must not let the story move on");
  stepNarrative(n, 1 / 60, { bodies: 0 });
  assert.equal(n.phase, "thinking");
});

test("the pause is a real beat: thinking lasts its full duration and emits nothing", () => {
  const n = createNarrative({ jobs: 1, feedGap: 0.1, think: 1.2, loop: false });
  stepNarrative(n, 0.2, { bodies: 0 });
  stepNarrative(n, 1 / 60, { bodies: 0 }); // clearing -> thinking
  assert.equal(n.phase, "thinking");
  let emitted = 0, elapsed = 0;
  while (n.phase === "thinking" && elapsed < 5) {
    emitted += stepNarrative(n, 1 / 60, { bodies: 0 }).emit;
    elapsed += 1 / 60;
  }
  assert.equal(emitted, 0, "nothing comes out during the pause");
  assert.ok(elapsed >= 1.2 && elapsed < 1.3, `thinking should last ~1.2s, took ${elapsed.toFixed(2)}s`);
});

test("the figure is only relaxed on the final beat", () => {
  const n = createNarrative({ loop: false });
  const seen = new Set();
  for (let t = 0; t < 30; t += 1 / 60) {
    stepNarrative(n, 1 / 60, { bodies: n.phase === "clearing" ? 0 : 0 });
    if (isRelaxed(n)) seen.add(n.phase);
  }
  assert.deepEqual([...seen], ["relaxing"]);
});

test("with loop on the whole cycle repeats, resetting its counters each time", () => {
  const n = createNarrative({ loop: true });
  const log = run(n, { seconds: 45 });
  assert.ok(n.cycles >= 2, `expected at least two cycles, got ${n.cycles}`);
  assert.equal(log.admits, (n.cycles + 1) * 7 - (7 - n.sent), "each cycle admits its full set of jobs");
  const order = log.phases.join(",");
  assert.ok(order.startsWith("feeding,clearing,thinking,emitting,relaxing,feeding"), `phase order was ${order}`);
});

test("feeding honours its cadence and catches up after a long frame", () => {
  const n = createNarrative({ jobs: 7, feedGap: 0.34, loop: false });
  // One 2.4s frame owes six arrivals (at .34 .68 1.02 1.36 1.70 2.04 2.38 -> 7th at 2.38).
  const out = stepNarrative(n, 2.4, { bodies: 0 });
  assert.equal(out.admit, 7, `a long frame should release what it owes, got ${out.admit}`);
  assert.equal(n.phase, "clearing");
});

test("a zero or negative dt advances nothing", () => {
  const n = createNarrative();
  const before = { ...n };
  const out = stepNarrative(n, -5, { bodies: 0 });
  assert.equal(out.admit, 0);
  assert.equal(n.t, before.t);
  assert.equal(n.phase, "feeding");
});

test("offersAllowed gates the output half of the metaphor", () => {
  const n = createNarrative({ loop: false });
  const allowedIn = new Set();
  for (let t = 0; t < 30; t += 1 / 60) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    if (offersAllowed(n)) allowedIn.add(n.phase);
  }
  assert.deepEqual([...allowedIn].sort(), ["emitting", "relaxing"]);
});

test("nominalCycleSeconds reports a pace that is not frantic", () => {
  const n = createNarrative();
  const s = nominalCycleSeconds(n);
  assert.ok(s > 6 && s < 16, `cycle should be unhurried but not glacial, got ${s.toFixed(1)}s`);
});
