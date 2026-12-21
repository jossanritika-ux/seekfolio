// The login panel's animated story. Progressive enhancement: hero-prototype.html ships the
// static screenshot, and this module swaps in the animated scene only when motion is welcome.
// With script disabled, or prefers-reduced-motion set, the panel stays exactly as authored.
//
// Nothing here is forked: the circle engine comes from bubbles-physics.js, the aperture and
// the aperture from portal-sim.js, and the pacing from hero-narrative.js. Both labs keep
// importing the same modules unchanged — the portal lab keeps its continuous feed and its
// offer cards; this page has neither.
import { logoImg } from "./logos.js";
import { FIXED_DT, addBody, advance, createWorld } from "./bubbles-physics.js";
import { absorbed, createPortal, funnelForce } from "./portal-sim.js";
import { createNarrative, isDone, isFast, isJumping, isRelaxed, stepNarrative } from "./hero-narrative.js";

// Sample companies with a mark in logos.js, so the panel never shows an empty circle.
const CAST = [
  ["Figma", "Senior Product Designer"],
  ["Stripe", "Backend Engineer"],
  ["Notion", "Software Engineer, Growth"],
  ["Linear", "Product Engineer"],
  ["Ramp", "Frontend Engineer"],
  ["Datadog", "Site Reliability Engineer"],
  ["Tidepool Labs", "Data Engineer"],
  ["Orbit Labs", "Infrastructure Engineer"],
  ["Lumen Health", "Health Data Scientist"],
];

// How hard the aperture pulls during the "light speed" beat. The bubble layer is hidden by
// then, so this is only flushing the tank to a genuinely empty state behind the streaks.
const FLUSH_LIFT = 5;

export function startHeroPanel() {
  const frame = document.querySelector(".hero-frame");
  const scene = document.querySelector("[data-scene]");
  if (!frame || !scene) return null;

  const still = matchMedia("(prefers-reduced-motion: reduce)");
  // The one gate. With motion reduced we never swap the screenshot out, never inline a
  // transform, and never schedule a frame.
  if (still.matches) return null;

  const tank = scene.querySelector("[data-tank]");
  const gooLayer = scene.querySelector("[data-goo]");
  const bubbleLayer = scene.querySelector("[data-bubbles]");
  const liveEl = document.querySelector("[data-hero-live]");
  if (!tank || !gooLayer || !bubbleLayer) return null;

  frame.classList.add("animate"); // hides the <img>, reveals the scene
  const DPR = Math.min(window.devicePixelRatio || 1, 2);
  const snap = (v) => Math.round(v * DPR) / DPR;

  const state = { world: null, portal: null, raf: 0, last: 0, seq: 0, cast: 0, flushed: false };
  const narrative = createNarrative();

  function size() {
    const r = tank.getBoundingClientRect();
    return { width: Math.max(240, Math.round(r.width)), height: Math.max(160, Math.round(r.height)) };
  }

  function layout() {
    const { width, height } = size();
    state.world = state.world || createWorld({ width, height, buoyancy: 150, gravity: 26, restitution: 0.62 });
    state.world.width = width;
    state.world.height = height;
    const aperture = Math.max(90, Math.round(width * 0.38));
    state.portal = createPortal({ y: 0, width: aperture, centerX: width / 2, reach: height * 0.7, pull: 700, lift: 230 });
    const mouth = scene.querySelector("[data-mouth]");
    if (mouth) mouth.style.width = `${aperture}px`;
  }

  function admit() {
    const world = state.world;
    const [company, title] = CAST[state.cast++ % CAST.length];
    const r = Math.round(Math.min(26, Math.max(13, size().width * 0.038)));
    const spread = state.portal.width * 0.42;
    const body = addBody(world, {
      id: `job-${state.seq++}`,
      company,
      r,
      x: Math.max(r, Math.min(world.width - r, state.portal.centerX + (Math.random() * 2 - 1) * spread)),
      y: world.height + r,
      vy: -130,
    });
    body.title = title;

    const el = document.createElement("div");
    el.className = "hero-bubble";
    el.style.width = el.style.height = `${r * 2}px`;
    // DOCUMENTED EXCEPTION to the "no innerHTML" rule, the same one both labs carry.
    // logoImg() returns an HTML string, and it is the only markup assigned this way here. It
    // is safe because its output is never composed from page text: either a data: SVG built
    // from the hardcoded MARKS table in logos.js, or a Google favicon URL whose host comes
    // from plainHostname() — the strict dotted-label whitelist in job-fields.js. The company
    // names above are hardcoded in this file, not user or API input.
    el.innerHTML = logoImg(company, "");

    const blob = document.createElement("div");
    blob.className = "hero-blob";
    blob.style.width = blob.style.height = `${r * 2}px`;
    gooLayer.append(blob);
    bubbleLayer.append(el);
    body.node = { el, blob };
  }

  function absorbReached() {
    const bodies = state.world.bodies;
    for (let i = bodies.length - 1; i >= 0; i--) {
      if (!absorbed(bodies[i], state.portal)) continue;
      bodies[i].node.el.remove();
      bodies[i].node.blob.remove();
      bodies.splice(i, 1);
    }
  }

  function draw() {
    for (const b of state.world.bodies) {
      const t = `translate(${snap(b.x - b.r)}px, ${snap(b.y - b.r)}px)`;
      b.node.el.style.transform = t;
      b.node.blob.style.transform = t;
    }
  }

  function frameStep(now) {
    state.raf = requestAnimationFrame(frameStep);
    const dtMs = state.last ? Math.min(now - state.last, 250) : 16;
    state.last = now;
    const dt = dtMs / 1000;

    const act = stepNarrative(narrative, dt, { bodies: state.world.bodies.length });
    for (let i = 0; i < act.admit; i++) admit();

    // Every beat's look is a class, so the figure and the streaks run on CSS transitions and
    // keyframes rather than per-frame maths.
    scene.classList.toggle("fast", isFast(narrative));
    scene.classList.toggle("jumping", isJumping(narrative));
    scene.classList.toggle("relaxed", isRelaxed(narrative));

    // Entering the fast beat, the aperture is given a much stronger pull. The bubble layer
    // is hidden by then, so this only flushes the tank to a real empty state behind the
    // streaks rather than being something the viewer watches.
    if (act.entered === "fast" && !state.flushed) {
      state.flushed = true;
      state.portal.lift *= FLUSH_LIFT;
      state.portal.reach = state.world.height * 2;
      state.portal.width = state.world.width * 2; // nothing can miss the mouth
      state.portal.centerX = state.world.width / 2;
    }

    for (const b of state.world.bodies) {
      const f = funnelForce(b, state.portal);
      b.vx += f.ax * dt;
      b.vy += f.ay * dt;
    }
    advance(state.world, dtMs, FIXED_DT);
    absorbReached();
    draw();

    // Terminal: the final frame is held by CSS, so the loop stops rather than idling.
    if (isDone(narrative)) {
      stop();
      if (liveEl) liveEl.textContent = "SeekFolio matched your portfolio against every new posting.";
    }
  }

  function start() {
    if (state.raf) return;
    state.last = 0;
    state.raf = requestAnimationFrame(frameStep);
  }
  function stop() {
    cancelAnimationFrame(state.raf);
    state.raf = 0;
  }

  layout();
  // Nothing should run while the tab is hidden.
  // Pause in a hidden tab, but never restart once the sequence has already finished —
  // coming back to the held frame must not schedule another frame.
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) stop();
    else if (!isDone(narrative)) start();
  });
  let resizeTimer = 0;
  window.addEventListener("resize", () => {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(layout, 150);
  });
  start();
  return { stop, start, narrative, state };
}
