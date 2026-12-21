// The hero panel's absorption: a bubble that reaches the card's bottom edge leaves the physics
// world and glides on under the card before it is removed. This is the owner's sample A, picked
// from three variants; the tests for the two that wobbled first went with them.
//
// absorbBeat and slideStep are pure, but hero-panel.js imports logos.js, which registers one
// document-level error listener at module scope (logos.js:33) to drop broken remote favicons.
// That single line is the only reason this file cannot be imported under plain node, so the stub
// below is exactly that listener and nothing more — it is not a DOM fake, and no test here
// touches it. The import is dynamic so the stub is installed first.
import test from "node:test";
import assert from "node:assert/strict";

globalThis.document ??= { addEventListener() {} };

const { absorbBeat, slideStep } = await import("../seekfolio-site/hero-panel.js");
const { FIXED_DT, advance, createWorld, addBody } =
  await import("../seekfolio-site/bubbles-physics.js");

// A body whose top has not yet reached the edge.
const climbing = () => ({ state: "idle", y: 120, r: 20 });
// A body pinned exactly at the edge, which is where the engine's wall clamp puts it.
const arrived = () => ({ state: "idle", y: 20, r: 20 });

const FRAME = 1 / 60;

test("a climbing bubble is left alone", () => {
  const b = climbing();
  assert.equal(absorbBeat(b), "wait");
  assert.equal(b.state, "idle", "state must not change before it arrives");
});

test("a bubble is not removed on the frame it touches the line", () => {
  // The owner's complaint in one assertion: touching the edge and being gone in the same frame
  // is what made it read as popping out of existence rather than going in.
  assert.equal(absorbBeat(arrived()), "slide");
});

test("the slide travels a full diameter before the bubble is removed", () => {
  // Removal must happen entirely out of sight: the whole body past the line, not just its top.
  const b = { y: 20, r: 20 };
  let t = 0;
  let verdict = "slide";
  while (verdict === "slide" && t < 5) { verdict = slideStep(b, FRAME); t += FRAME; }
  assert.equal(verdict, "consume");
  assert.ok(b.y + b.r <= 0, `removed at y=${b.y} with the body still poking out below the line`);
  assert.ok(t > 0.15, `slide took ${t}s — too fast to read as travel`);
  assert.ok(t < 0.6, `slide took ${t}s — too slow, it holds up the figure`);
});

test("the slide moves the bubble upward on every step", () => {
  const b = { y: 20, r: 20 };
  const first = b.y;
  slideStep(b, FRAME);
  assert.ok(b.y < first, "a sliding bubble must keep rising, not sit still");
});

test("the stall backstop skips straight to removal", () => {
  // force must not hand a wedged bubble to the slide and make the stall last even longer.
  assert.equal(absorbBeat(climbing(), true), "consume");
  assert.equal(absorbBeat(arrived(), true), "consume");
});

test("the engine itself cannot carry a body past the line, which is why it is detached", () => {
  // Pins the reason slideStep exists at all: walls() clamps y to r, so a body left in the world
  // can never travel behind the card no matter how much lift it is given.
  const world = createWorld({
    width: 625, height: 386, buoyancy: 4000, gravity: 0, restitution: 0.02,
  });
  const b = addBody(world, { id: "pinned", r: 27, x: 300, y: 27, vy: -2000 });
  for (let i = 0; i < 60; i++) advance(world, 1000 / 60, FIXED_DT);
  assert.equal(b.y, b.r, "the engine clamps to the ceiling; the slide must happen outside it");
});
