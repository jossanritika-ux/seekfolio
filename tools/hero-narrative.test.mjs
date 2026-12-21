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
  isFigureUp,
  isPanelPlaying,
  nominalRunSeconds,
  stepNarrative,
} from "../seekfolio-site/hero-narrative.js";

// Drives the machine on a synthetic clock, modelling a rise area that absorbs each admitted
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
  assert.equal(isFigureUp(n), false);
  assert.equal(isDone(n), false);
  assert.deepEqual(PHASES, ["slow", "clearing", "pop", "held"]);
});

test("the four beats run in order, exactly once, and stop", () => {
  const n = createNarrative();
  const log = run(n, { seconds: 30 });
  assert.deepEqual(log.phases, ["slow", "clearing", "pop", "held"]);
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
  assert.deepEqual([...new Set(log.admitPhases)], ["slow"], "nothing is released after the intake");
});

test("every bubble must genuinely be absorbed before the figure appears", () => {
  const n = createNarrative({ jobs: 1, feedGap: 0.1 });
  stepNarrative(n, 0.2, { bodies: 1 });
  assert.equal(n.phase, "clearing", "the intake hands straight to clearing with no beat between");
  for (let i = 0; i < 600; i++) stepNarrative(n, 1 / 60, { bodies: 1 }); // 10s with one stuck
  assert.equal(n.phase, "clearing", "a bubble still rising must hold the story");
  assert.equal(isFigureUp(n), false, "the figure must not appear over a job still in flight");
  stepNarrative(n, 1 / 60, { bodies: 0 });
  assert.equal(n.phase, "pop");
  assert.equal(isFigureUp(n), true);
});


// The owner's coupling: "in hero panel video shud run till stick man moves". The figure
// arriving is the only thing that stops playback, so the two predicates must be exact
// complements at every tick — never both true, never both false, and the single handover
// must land on the pop beat.
test("the panel plays until the figure moves, and the handover happens exactly once", () => {
  const n = createNarrative();
  const handovers = [];
  let wasPlaying = isPanelPlaying(n);
  assert.equal(wasPlaying, true, "the video plays from the first beat");
  for (let t = 0; t < 30; t += 1 / 60) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    assert.notEqual(isPanelPlaying(n), isFigureUp(n), `both agreed in phase ${n.phase}`);
    if (isPanelPlaying(n) !== wasPlaying) {
      handovers.push({ to: isPanelPlaying(n), phase: n.phase });
      wasPlaying = isPanelPlaying(n);
    }
  }
  assert.equal(handovers.length, 1, "playback must stop once and never resume");
  assert.deepEqual(handovers[0], { to: false, phase: "pop" });
});

test("the figure stays up once it has arrived, so the final frame never reverts", () => {
  const n = createNarrative();
  run(n, { seconds: 20 });
  for (let i = 0; i < 1200; i++) {
    stepNarrative(n, 1 / 60, { bodies: 0 });
    assert.equal(isFigureUp(n), true);
    assert.equal(isPanelPlaying(n), false, "a held panel must not start decoding again");
  }
});

test("the slow beat honours its cadence and catches up after a long frame", () => {
  const n = createNarrative({ jobs: 5, feedGap: 0.5 });
  const out = stepNarrative(n, 2.6, { bodies: 0 });
  assert.equal(out.admit, 5, `a long frame should release what it owes, got ${out.admit}`);
  assert.equal(n.phase, "clearing");
});

// The intake is the thing the owner asked to lengthen ("they shud be incoming for more time"),
// and it is also the thing most likely to push the sequence past the 10.0s clip the panel
// plays. Pin both ends so a future tweak cannot quietly break either.
test("the default intake is sustained but still fits inside the 10s clip", () => {
  const n = createNarrative();
  assert.ok(n.o.jobs >= 12, `expected a sustained intake, got ${n.o.jobs} jobs`);
  const intake = n.o.jobs * n.o.feedGap;
  assert.ok(intake >= 4.5, `expected the edge to stay busy for a while, got ${intake.toFixed(2)}s`);
  // The real run adds one bubble's travel time on top of this; the probe measures that. The
  // video only has to cover up to the pop, since the still is cut in there.
  assert.ok(nominalRunSeconds(n) < 9, `must leave room for the tail, got ${nominalRunSeconds(n).toFixed(2)}s`);
});

test("a zero or negative dt advances nothing", () => {
  const n = createNarrative();
  const out = stepNarrative(n, -5, { bodies: 0 });
  assert.equal(out.admit, 0);
  assert.equal(n.t, 0);
  assert.equal(n.phase, "slow");
});

test("nominalRunSeconds reports an unhurried run that cannot outlast the 10s clip", () => {
  const s = nominalRunSeconds(createNarrative());
  assert.ok(s > 4 && s < 10, `expected a few seconds under the clip length, got ${s.toFixed(1)}s`);
});
