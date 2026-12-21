// The story the login panel tells, once: a few jobs rise at a readable pace, the rise
// accelerates until individual bubbles stop being things and become throughput, the tank
// genuinely empties, the figure jumps, then settles with its feet up and the frame holds.
//
// Pure state machine — no DOM, no timers, no globals — so tools/hero-narrative.test.mjs can
// drive it on a synthetic clock. It emits actions and takes one fact back, how many bodies
// are still in the tank, which is what makes "empty" a real terminal condition rather than a
// duration someone guessed.
//
// There is no loop and no offer emission: the owner chose play-once-and-hold, and dropped
// the offer cards from this page so the panel stays calm beside the sign-in buttons.

export const PHASES = ["slow", "fast", "clearing", "jump", "settle", "held"];

const DEFAULTS = {
  jobs: 5, // bubbles released during the legible beat
  feedGap: 0.5, // seconds between them — slow enough to read the logos
  fast: 2.2, // the "light speed" beat
  jump: 0.75,
  settle: 0.9,
};

export function createNarrative(opts = {}) {
  return { o: { ...DEFAULTS, ...opts }, phase: "slow", t: 0, sent: 0 };
}

function enter(n, phase, out) {
  n.phase = phase;
  n.t = 0;
  out.entered = phase;
}

// One tick. `facts.bodies` is the number of bubbles still in the tank.
//
// `out.phase` is the beat this tick's actions belong to, which is the beat it started in.
// `out.entered` carries a newly entered beat when there is one, and `n.phase` is always
// current. Keeping the three distinct stops an action being attributed to the wrong beat.
export function stepNarrative(n, dt, facts = {}) {
  const bodies = facts.bodies ?? 0;
  const out = { admit: 0, phase: n.phase, entered: null };
  n.t += Math.max(0, dt);

  switch (n.phase) {
    case "slow":
      // Arrivals are scheduled off the phase clock, so a long frame releases what it owes
      // rather than dropping it.
      while (n.sent < n.o.jobs && n.t >= (n.sent + 1) * n.o.feedGap) {
        out.admit++;
        n.sent++;
      }
      if (n.sent >= n.o.jobs) enter(n, "fast", out);
      break;

    case "fast":
      // No new bodies: the streaks are scenery, and whatever is still rising is being
      // flushed out. Nothing individual is meant to be legible here.
      if (n.t >= n.o.fast) enter(n, "clearing", out);
      break;

    case "clearing":
      // Waits on the tank actually being empty, however long that takes.
      if (bodies === 0) enter(n, "jump", out);
      break;

    case "jump":
      if (n.t >= n.o.jump) enter(n, "settle", out);
      break;

    case "settle":
      if (n.t >= n.o.settle) enter(n, "held", out);
      break;

    case "held":
      // Terminal. The caller stops its loop here rather than idling.
      break;
  }

  return out;
}

export const isFast = (n) => n.phase === "fast";
export const isJumping = (n) => n.phase === "jump";
// The figure holds the relaxed pose from the settle beat onward.
export const isRelaxed = (n) => n.phase === "settle" || n.phase === "held";
// Once this is true nothing further will change and no frame need be scheduled.
export const isDone = (n) => n.phase === "held";

// Longest the sequence can take, ignoring how long the tank takes to drain.
export function nominalRunSeconds(n) {
  const o = n.o;
  return o.jobs * o.feedGap + o.fast + o.jump + o.settle;
}
