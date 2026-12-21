// The five-beat story the login panel tells: jobs in, the tank empties, a deliberate pause,
// offers out, then the figure relaxes. Pure state machine — no DOM, no timers, no globals —
// so tools/hero-narrative.test.mjs can drive it with a synthetic clock.
//
// It emits *actions* rather than doing anything: the caller admits a job when `admit` is
// non-zero and emits an offer when `emit` is. Phase changes are driven by elapsed time and
// by one fact from the caller, how many bodies are still in the tank, which is what lets the
// "submerge" beat genuinely wait for an empty tank instead of guessing a duration.

export const PHASES = ["feeding", "clearing", "thinking", "emitting", "relaxing"];

const DEFAULTS = {
  jobs: 7, // how many bubbles enter per cycle
  feedGap: 0.34, // seconds between arrivals
  think: 1.2, // the beat after the last bubble is absorbed; the pause is the point
  offers: 3,
  offerGap: 0.55,
  relax: 3, // how long the relaxed pose is held before the cycle restarts
  loop: true,
};

export function createNarrative(opts = {}) {
  return { o: { ...DEFAULTS, ...opts }, phase: "feeding", t: 0, sent: 0, emitted: 0, cycles: 0 };
}

function enter(n, phase, out) {
  n.phase = phase;
  n.t = 0;
  out.entered = phase;
}

function restart(n, out) {
  n.sent = 0;
  n.emitted = 0;
  enter(n, "feeding", out);
}

// One tick. `facts.bodies` is the number of bubbles still in the tank.
//
// `out.phase` is the beat this tick's actions belong to, which is the beat it started in —
// the last offer of a cycle is emitted by the emitting beat even though the same tick then
// moves on to relaxing. `out.entered` carries the newly entered beat when there is one, and
// `n.phase` is always the current beat. Keeping those three distinct matters: a caller that
// read the post-transition phase would attribute that final offer to the wrong beat.
export function stepNarrative(n, dt, facts = {}) {
  const bodies = facts.bodies ?? 0;
  const out = { admit: 0, emit: 0, phase: n.phase, entered: null };
  n.t += Math.max(0, dt);

  switch (n.phase) {
    case "feeding":
      // Arrivals are scheduled off the phase clock, so a long frame releases the ones it
      // owes rather than dropping them.
      while (n.sent < n.o.jobs && n.t >= (n.sent + 1) * n.o.feedGap) {
        out.admit++;
        n.sent++;
      }
      if (n.sent >= n.o.jobs) enter(n, "clearing", out);
      break;

    case "clearing":
      // Waits on the tank actually being empty. No offer may appear during this beat.
      if (bodies === 0) enter(n, "thinking", out);
      break;

    case "thinking":
      if (n.t >= n.o.think) enter(n, "emitting", out);
      break;

    case "emitting":
      while (n.emitted < n.o.offers && n.t >= n.emitted * n.o.offerGap) {
        out.emit++;
        n.emitted++;
      }
      if (n.emitted >= n.o.offers) enter(n, "relaxing", out);
      break;

    case "relaxing":
      // With loop off the story holds on its payoff instead of resetting.
      if (n.o.loop && n.t >= n.o.relax) {
        n.cycles++;
        restart(n, out);
      }
      break;
  }

  return out;
}

// The figure is only relaxed on the last beat; everything before it is "working".
export const isRelaxed = (n) => n.phase === "relaxing";

// Offers may only exist from the emitting beat onward — the whole point of the delay is that
// nothing comes out while jobs are still going in.
export const offersAllowed = (n) => n.phase === "emitting" || n.phase === "relaxing";

// Longest the cycle can take, ignoring how long the tank takes to drain (which depends on the
// simulation). Useful for sanity-checking that the pacing is not frantic.
export function nominalCycleSeconds(n) {
  const o = n.o;
  return o.jobs * o.feedGap + o.think + Math.max(0, o.offers - 1) * o.offerGap + o.relax;
}
