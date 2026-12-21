// The story the login panel tells, once: jobs rise from below the panel at one steady,
// readable pace across the whole width of its bottom edge, each is absorbed where the card
// covers it, and once the last one is gone the office scene appears above the panel and holds.
//
// There is no acceleration beat. An earlier version had a "light speed" phase that hid the
// bubbles behind speed lines; the owner removed both, so nothing here streaks, blurs or
// speeds up — the whole sequence is one legible rise.
//
// Pure state machine — no DOM, no timers, no globals — so tools/hero-narrative.test.mjs can
// drive it on a synthetic clock. It emits actions and takes one fact back, how many bubbles
// are still rising, which is what makes "empty" a real terminal condition rather than a
// duration someone guessed.
//
// There is no loop, no offer emission and no settle beat: the owner chose play-once-and-hold,
// dropped the offer cards from this page, and the ending is the figure appearing and holding
// rather than a pose that animates further after it arrives.

export const PHASES = ["slow", "clearing", "pop", "held"];

const DEFAULTS = {
  jobs: 18, // bubbles released across the intake
  feedGap: 0.286, // the owner's rate=3.5/s, dialled on the portal lab
  pop: 0.55, // the scene's entrance, after which nothing moves
};

export function createNarrative(opts = {}) {
  return { o: { ...DEFAULTS, ...opts }, phase: "slow", t: 0, sent: 0 };
}

function enter(n, phase, out) {
  n.phase = phase;
  n.t = 0;
  out.entered = phase;
}

// One tick. `facts.bodies` is the number of bubbles still rising below the panel.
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
      if (n.sent >= n.o.jobs) enter(n, "clearing", out);
      break;

    case "clearing":
      // Not a pause: the last arrivals are still visibly rising here. It waits on the last
      // bubble actually being absorbed, however long that takes, which is what makes "when
      // all the bubbles have gone" true rather than approximately true.
      if (bodies === 0) enter(n, "pop", out);
      break;

    case "pop":
      if (n.t >= n.o.pop) enter(n, "held", out);
      break;

    case "held":
      // Terminal. The held frame is CSS, so the caller stops its loop here rather than idling.
      break;
  }

  return out;
}

// The scene is absent until the bubbles are gone, then it arrives and stays. Nothing inside it
// moves afterwards: the payoff is the scene arriving, not a pose changing.
export const isFigureUp = (n) => n.phase === "pop" || n.phase === "held";
// The panel's video runs until the figure moves — the scene's entrance is what stops playback.
export const isPanelPlaying = (n) => !isFigureUp(n);
// Once this is true nothing further will change and no frame need be scheduled.
export const isDone = (n) => n.phase === "held";

// Longest the sequence can take, ignoring how long the last bubbles take to be absorbed. The
// real run is this plus one bubble's travel time, and it has to stay inside the 10.0s clip the
// panel plays — see the probe numbers in the commit message.
export function nominalRunSeconds(n) {
  const o = n.o;
  return o.jobs * o.feedGap + o.pop;
}
