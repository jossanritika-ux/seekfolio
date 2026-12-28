// The login panel's animated story. Progressive enhancement: hero-prototype.html ships the
// static screenshot, and this module swaps in the video and the out-of-panel animation only
// when motion is welcome. With script disabled, or prefers-reduced-motion set, the panel
// stays exactly as authored — the still, no bubbles, no figure, no scheduled frame.
//
// The geometry, because it is the thing that has been got wrong the most: nothing animated
// lives inside the panel. The bubbles rise through page space BELOW the panel and are
// absorbed at the panel's own bottom edge, which is the boundary and is not drawn — the card
// edge already is the mark. The figure appears in page space ABOVE the panel. The panel
// itself only plays a video, and stops playing it the moment the figure arrives.
//
// Nothing here is forked: the circle engine comes from bubbles-physics.js and the pacing from
// hero-narrative.js. portal-sim.js is deliberately NOT imported — an aperture models a narrow
// opening you have to be steered into, and this page's opening is the full width of the
// panel, so absorption is a plain edge test and the funnel force has nothing to do.
import { logoImg } from "./logos.js";
import { FIXED_DT, addBody, advance, createWorld, radiusFor } from "./bubbles-physics.js";
import { createNarrative, isDone, isFigureUp, stepNarrative } from "./hero-narrative.js";

// Sample companies, each resolvable to a logo so the panel never shows an empty circle. The
// count is what radiusFor reads, exactly as in the portal lab, so a company with more new
// jobs arrives as a bigger bubble.
//
// The fourth column is a logo domain, and it is how the five companies the owner asked for
// (Netflix, Google, Amazon, Apple, Bubble.io) are served WITHOUT editing logos.js, which is on
// the do-not-touch list. logoImg(company, domain) already takes a domain and runs it through
// plainHostname() — the strict dotted-label whitelist at job-fields.js:75 — before building the
// favicon URL, so passing it from here is the mechanism the function was written for. The nine
// originals pass "" and keep resolving through logos.js's own MARKS and DOMAINS tables, exactly
// as before. Nothing in logos.js changes and no new asset or CSP allowance is needed.
//
// ELEVEN companies, all real brands showing their own favicon. The three fictional MARKS
// companies (Tidepool Labs, Orbit Labs, Lumen Health) were dropped by instruction: they rendered
// as flat opaque squares in a made-up brand colour, and the owner wants real marks throughout.
// Nothing goes in logos.js's MARKS table, and nothing fictional is added anywhere.
//
// The narrative releases 18 bubbles against 11 companies, so 11 distinct logos appear and 7
// repeat. NOTE the side effect, which is real and was measured rather than assumed: Orbit Labs
// held the top job count of 18, so dropping it moves MAX_COUNT to 17 (Datadog). radiusFor scales
// by sqrt(count / maxCount), so every bubble is now fractionally larger and Datadog reaches the
// 27px ceiling that only an 18 used to. Measured effect: diameters 37.1-53.1px -> 37.5-54.0px,
// per-bubble transit 2.17-2.20s (mean 2.18-2.19s across runs), peak concurrent unchanged at 8,
// drain 6.65s. Small, but it is a
// physics change arriving from a casting decision, which is the kind of drift worth writing
// down rather than discovering later.
const CAST = [
  ["Figma", "Senior Product Designer", 14, ""],
  ["Stripe", "Backend Engineer", 9, ""],
  ["Notion", "Software Engineer, Growth", 6, ""],
  ["Linear", "Product Engineer", 11, ""],
  ["Ramp", "Frontend Engineer", 4, ""],
  ["Datadog", "Site Reliability Engineer", 17, ""],
  ["Netflix", "Senior UX Designer", 13, "netflix.com"],
  ["Google", "Staff Software Engineer", 16, "google.com"],
  ["Amazon", "Product Designer", 15, "amazon.com"],
  ["Apple", "Design Technologist", 8, "apple.com"],
  ["Bubble.io", "Frontend Engineer, Editor", 5, "bubble.io"],
];

// The owner's dialled size. They tuned against portal-lab's 16/38 base and took the multiplier
// to 0.7 over three consecutive URLs (1.0 -> 0.85 -> 0.7), so 16x0.7 / 38x0.7 = 11/27, giving
// 22-53px diameters. Deliberately smaller than either lab: an earlier "bubbles-lab has better
// bigger bubbles" remark is superseded by their own dialling twice in the opposite direction.
const BASE_R = { min: 11, max: 27 };

// How far below the bottom of the viewport the world extends. A bubble spawns in here, out of
// sight, and rises into view across the screen's bottom edge. One diameter of the largest bubble
// (53px) would be the minimum; this is comfortably more, so even the biggest is fully hidden
// before it starts and the entrance never pops.
const LEAD_IN = 110;

// The owner's max=40. Mirrors portal-lab's ceiling so the two behave alike: past this the feed
// waits rather than piling up. Whether it binds is a measured question, not an assumption.
const MAX_AIR = 40;
const MAX_COUNT = Math.max(...CAST.map(([, , count]) => count));

// Spawn positions step across the width by the golden ratio instead of being drawn at random.
// Uniform random over only ~14 arrivals clumps: a measured run put every bubble between x=125
// and x=505 of a 625px band, leaving both ends of the panel's edge bare, which is the opposite
// of "cover all bottom of video panel". A golden-ratio stride is low-discrepancy, so any number
// of arrivals is spread evenly across the full span and consecutive ones are never adjacent.
const GOLDEN_STEP = 0.618033988749895;

// "make the bubbles colorful combination like [bubbles-lab]". Copied from bubbles-lab.js:88-89
// rather than imported, because that page is not to be touched or depended on — same rule the
// rest of this file follows for its bubble styling. Same seven colours, same hash, so a bubble
// backstop here is assigned exactly as it is there.
//
// Worth knowing before expecting a visual change: in bubbles-lab.js this palette is applied ONLY
// on the `!el.firstElementChild` branch, i.e. to a company with no logo at all. The lab's row
// looks colourful because its companies are all in logos.js's MARKS table, which draws each one
// as an opaque square in its own brand colour — and those brand colours happen to be these same
// seven. So the palette is a copy of what MARKS already paints, not the reason the lab is bright.
const COLOURS = ["#0E7C86", "#B4532A", "#2F6B3B", "#5B4636", "#C47F20", "#1F4E8C", "#7A3E8E"];
const hash = (s) => [...s].reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 7);

// A bubble is absorbed when its top edge reaches the top of the rise area, which is flush
// with the panel's bottom edge. The engine clamps a body to exactly y === r at that wall, so
// the half-pixel of slack only guards against float drift, never against a gap.
const ABSORB_SLOP = 0.5;

// "bubbles touch bottom and vanish but dont seem like going inside". They didn't: the body could
// not travel a single pixel past the line. bubbles-physics.js:141 clamps `b.y < b.r` to exactly
// `b.y = b.r`, so the edge is a hard ceiling, and removal fired on contact with it. Touch and
// gone, in one frame, with no distance covered behind the card — nothing to read as "going in".
//
// So the slide takes the body OUT of the world and moves it the rest of the way by hand. Leaving
// it in and pushing harder cannot work: walls() would clamp it back to the ceiling on every
// iteration of every step. Detaching is also what keeps bubbles-physics.js untouched.
//
// What makes the slide visible is the clip, NOT the panel's z-index. .hero-rise is
// `overflow: hidden` and its top edge IS the card's bottom edge, so a bubble crossing that line
// is cropped there progressively, which is exactly what occlusion by the card would look like
// since the card sits immediately above it and is opaque. (The panel's z-index: 1 is real and
// does order it above the bubble layer, but it never gets to do any work — the clip crops at the
// same line first. The CSS comment claiming this box "clips at the screen edge, never at the
// card" is wrong about that, and is corrected there.)
//
// One full diameter, so the body is entirely past the line before it is removed and the removal
// itself is never visible. SLIDE_SPEED is a plain constant rate rather than continued buoyancy:
// once detached it has no forces, and a steady glide reads as committed travel rather than drift.
//
// This is the owner's sample A, picked from three they watched side by side. The two that lost
// both held the bubble against the edge with the engine's `crawling` wobble before releasing it;
// that plumbing, HOLD_SECONDS and the ?sample= switch are all gone rather than left dormant.
const SLIDE_SPEED = 150;

// `clearing` waits on the tank genuinely emptying, which is the right gate and also a single
// point of failure: one body that cannot reach the edge holds the phase forever, so the scene
// never appears and the video never pauses. That is exactly the stall the owner photographed.
// After this long, whatever is left is absorbed anyway. It is a backstop, not the mechanism —
// if it ever fires the physics is wrong, so it says so in the console. Measured worst-case at
// buoyancy 210 is 2.13s of travel plus the 0.36s slide = 2.49s, so 6s cannot trip on a merely
// slow bubble: an earlier 4s limit did exactly that, deleting a bubble that was still climbing
// normally.
const CLEARING_LIMIT = 6;

// Phones (the login page's one-column layout, max-width 800px in login.html). There the panel sits
// below the text, usually below the fold, so "panel bottom to the bottom of the viewport" is zero or
// negative and the bubbles had no room at all. Instead the rise area gets a fixed band under the
// panel that lengthens the page (login.html puts it in the flow at that width), with smaller
// bubbles and fewer of them in the air, so a 360-400px wide band reads as intentional, not crowded.
export const PHONE = { maxWidth: 800, rise: 180, scale: 0.7, maxAir: 5 };
export const isPhone = (width) => width <= PHONE.maxWidth;
// The rise area's height: the fixed phone band, or on wider screens the measured distance from the
// panel's bottom edge to the fold (never negative).
export const riseHeight = (width, innerHeight, panelBottom) =>
  isPhone(width) ? PHONE.rise : Math.max(0, Math.round(innerHeight - panelBottom));

// One body's absorption beat, as a pure decision so tools/hero-panel.test.mjs can drive it
// without a DOM. Returns "wait" (still climbing), "slide" (detach and glide in behind the card)
// or "consume" (the stall backstop only). The caller owns the detaching and the removal.
//
// Note there is no dt and no state: arriving at the line hands the body straight to the slide,
// so nothing here has a clock to keep.
export function absorbBeat(body, force = false) {
  if (force) return "consume";
  // The engine clamps an overshooting body to exactly y === r, so a body that reaches the edge
  // always satisfies this: the slop guards float drift, not speed.
  if (body.y - body.r > ABSORB_SLOP) return "wait";
  return "slide";
}

// A detached body's glide behind the card. It is out of world.bodies by now, so nothing else
// moves it and walls() can no longer clamp it back to the ceiling. Done once the whole body is
// past the line — a full diameter — so the removal happens entirely out of sight.
export function slideStep(body, dt) {
  body.y -= SLIDE_SPEED * dt;
  return body.y + body.r <= 0 ? "consume" : "slide";
}

export function startHeroPanel() {
  const stage = document.querySelector("[data-stage]");
  const rise = document.querySelector("[data-rise]");
  const panel = document.querySelector(".hero-panel");
  const frame = document.querySelector(".hero-frame");
  if (!stage || !rise || !panel || !frame) return null;

  const still = matchMedia("(prefers-reduced-motion: reduce)");
  // The one gate. With motion reduced we never swap the screenshot out, never create a
  // bubble or the figure, never load the video, and never schedule a frame.
  if (still.matches) return null;

  const gooLayer = rise.querySelector("[data-goo]");
  const bubbleLayer = rise.querySelector("[data-bubbles]");
  const video = frame.querySelector("[data-panel-video]");
  const liveEl = document.querySelector("[data-hero-live]");
  if (!gooLayer || !bubbleLayer) return null;

  // Reveals the video over the still, and lets the bubbles and figure paint. Until this
  // class is set the markup is the shipped still-screenshot panel and nothing else.
  stage.classList.add("animate");

  const DPR = Math.min(window.devicePixelRatio || 1, 2);
  const snap = (v) => Math.round(v * DPR) / DPR;

  // `sliding` holds the bodies that have left the world and are gliding in behind the card. They
  // are deliberately NOT in world.bodies: the engine would clamp them straight back to the
  // ceiling. They still have nodes, still get drawn, and still count as "not yet gone".
  const state = {
    world: null, raf: 0, last: 0, seq: 0, cast: 0, lane: Math.random(), clearing: 0, sliding: [],
  };
  const narrative = createNarrative();

  // The rise area runs from the panel's bottom edge to the bottom of the viewport. There is no
  // CSS expression for "distance from here to the bottom of the screen", so it is measured and
  // set here — and measuring it is also what keeps the element from extending past the fold and
  // adding scroll height to a page that is meant to be exactly one screenful.
  // On a phone it is a fixed band instead (PHONE above), because there the panel is below the fold.
  function fitRise() {
    const h = riseHeight(window.innerWidth, window.innerHeight, panel.getBoundingClientRect().bottom);
    rise.style.height = `${h}px`;
    return h;
  }

  function size() {
    const r = rise.getBoundingClientRect();
    // No clamp. The previous Math.max(120, …) floor silently invented a 120px world whenever the
    // element measured shorter, and a body spawned at `height - r` in that invented world began
    // two thirds of the way up with almost nowhere to travel — which is what wedged a bubble
    // under the panel and stalled the whole sequence behind it. If the measurement is
    // unavailable the panel declines to run rather than substituting a number.
    return { width: Math.round(r.width), height: Math.round(r.height) };
  }

  function layout() {
    fitRise();
    const { width, height } = size();
    if (width <= 0 || height <= 0) return false;
    // The world is taller than the visible area by LEAD_IN. That surplus sits below the bottom
    // of the screen, so a bubble spawns off-screen and the first thing anyone sees of it is its
    // top edge crossing the bottom of the viewport — "coming from boundary of my screen from
    // bottom" — rather than appearing out of thin air in a strip under the card.
    const worldHeight = height + LEAD_IN;
    // The owner's own numbers, dialled on the portal lab and handed over as a URL:
    // #rate=3.5&buoy=400&grav=34&rest=0.02&max=40&size=0.7. buoyancy has since been walked down
    // by hand, 400 -> 310 -> 210, each time as a bare "rise speed" instruction; 210 is where it
    // settled. Net lift is 34 - 210 = -176 px/s², now close to the labs' own -136 rather than
    // nearly three times it. restitution 0.02 is essentially no bounce at all, far below the
    // 0.6-0.8 band that bubbles-physics.js:10 calls "liquid-ish" — bodies stack dead rather than
    // jostle. All applied as given, not split toward the documented range, because they chose
    // them with live bubbles in front of them. Each is one constant on one line.
    state.world = state.world
      || createWorld({ width, height: worldHeight, buoyancy: 210, gravity: 34, restitution: 0.02 });
    state.world.width = width;
    state.world.height = worldHeight;
    return true;
  }

  function admit() {
    const world = state.world;
    const phone = isPhone(window.innerWidth), k = phone ? PHONE.scale : 1;
    if (world.bodies.length >= (phone ? PHONE.maxAir : MAX_AIR)) return;
    const [company, title, count, domain] = CAST[state.cast++ % CAST.length];
    const r = radiusFor(count, { min: BASE_R.min * k, max: BASE_R.max * k, maxCount: MAX_COUNT });
    // Across the FULL width of the panel's bottom edge, with one radius of margin at each end
    // so nothing spawns half off the side. Deliberately not portal-lab.js:307's narrow
    // centred mouth: here the whole edge is the opening, so the whole edge should be busy.
    state.lane = (state.lane + GOLDEN_STEP) % 1;
    const x = r + state.lane * Math.max(0, world.width - r * 2);
    const body = addBody(world, {
      id: `job-${state.seq++}`,
      company,
      count,
      r,
      x,
      // The engine clamps a body to `world.height - r` at the floor, so that IS the lowest a
      // body can start. The off-screen lead-in is built into world.height instead, which is how
      // a bubble gets to begin below the fold without the engine hauling it back into view.
      y: world.height - r,
      vy: -60,
    });
    body.title = title;

    const el = document.createElement("div");
    el.className = "hero-bubble";
    el.style.width = el.style.height = `${r * 2}px`;
    // DOCUMENTED EXCEPTION to the "no innerHTML" rule, the same one both labs carry.
    // logoImg() returns an HTML string, and it is the only markup assigned this way here. It
    // is safe because its output is never composed from page text: either a data: SVG built
    // from the hardcoded MARKS table in logos.js, or a Google favicon URL whose host comes
    // from plainHostname() — the strict dotted-label whitelist in job-fields.js. Both the company
    // names and the domains above are hardcoded in CAST in this file, not user or API input, and
    // the domain is whitelisted again inside logoImg regardless of where it came from.
    el.innerHTML = logoImg(company, domain);

    // The hashed colour ONLY backs a bubble that has no logo at all, which is exactly
    // bubbles-lab.js:108's `if (!el.firstElementChild)` guard. A bubble whose logo rendered keeps
    // the neutral backstop from the stylesheet, so no company gets a coloured rim it does not own
    // — that was a real defect: Datadog's purple mark sat in an amber ring and Google's in a
    // purple one, because the colour is hashed from the name and owes nothing to the artwork.
    //
    // UNREACHABLE WITH THE CURRENT CAST, and worth stating rather than implying a live fallback.
    // logoImg returns "" only when a company has neither a MARKS entry nor any resolvable domain.
    // All eleven resolve: the five new ones pass a domain from CAST, and the original six are all
    // in logos.js's DOMAINS table. So firstElementChild is always an <img> here and this branch
    // cannot fire today. It fires if a future CAST row is added with no domain and no mark, which
    // is the one way to get an empty circle — the case it exists to catch.
    //
    // It does NOT catch a logo that fails to load. logos.js:33 removes a broken remote <img>
    // asynchronously, long after this synchronous check, and in practice it never fires at all:
    // the favicon service answers an unknown domain with a decodable 404 body (a grey globe), so
    // no error event is raised. A bubble in that state shows the grey globe, not this colour.
    if (!el.firstElementChild) el.style.background = COLOURS[hash(company) % COLOURS.length];

    const blob = document.createElement("div");
    blob.className = "hero-blob";
    blob.style.width = blob.style.height = `${r * 2}px`;
    gooLayer.append(blob);
    bubbleLayer.append(el);
    body.node = { el, blob };
  }

  function drop(body) {
    body.node.el.remove();
    body.node.blob.remove();
  }

  // The absorption: the panel's bottom edge takes whatever reaches it, but not instantly. A
  // body that arrives leaves the world and glides on under the card before it is removed. No
  // graphic marks any of it — the bubble is cropped at the card's bottom edge as it crosses, and
  // that cropping is the whole effect.
  // `force` is the stall backstop, not the normal path, and it skips straight to removal.
  function absorbReached(dt, force = false) {
    const bodies = state.world.bodies;
    for (let i = bodies.length - 1; i >= 0; i--) {
      const body = bodies[i];
      const beat = absorbBeat(body, force);
      if (beat === "consume") {
        drop(body);
        bodies.splice(i, 1);
      } else if (beat === "slide") {
        // Out of the world, into the glide. This is the step that lets it travel past the line
        // at all — while it is still in world.bodies, walls() pins it to the ceiling.
        body.state = "sliding";
        bodies.splice(i, 1);
        state.sliding.push(body);
      }
    }
    for (let i = state.sliding.length - 1; i >= 0; i--) {
      if (force || slideStep(state.sliding[i], dt) === "consume") {
        drop(state.sliding[i]);
        state.sliding.splice(i, 1);
      }
    }
  }

  function draw() {
    for (const b of [...state.world.bodies, ...state.sliding]) {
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

    // The gate counts the gliding bodies too. They have left the world but are still on screen,
    // and `clearing` means "the intake is empty", not "world.bodies is empty" — without this the
    // figure would pop while the last bubble was still visibly sliding in under the card.
    const act = stepNarrative(narrative, dt, {
      bodies: state.world.bodies.length + state.sliding.length,
    });
    for (let i = 0; i < act.admit; i++) admit();

    // The scene's entrance is a class, so it runs on a CSS keyframe rather than per-frame
    // maths. There is no "fast" class any more: the light-speed beat and its speed lines are
    // both gone, so nothing accelerates and nothing is hidden behind an effect.
    stage.classList.toggle("up", isFigureUp(narrative));

    // "in hero panel video shud run till stick man moves": the scene's arrival is the figure
    // moving, so that is the beat that stops playback. A real pause(), not a frozen element —
    // nothing should still be decoding on the hold. The still is cut in at the same instant,
    // because the frame the clip stops on is the bottom of a page scroll with a burned-in
    // caption and it would otherwise be held for the whole sign-in.
    if (act.entered === "pop" && video) {
      video.pause();
      // Order matters: reveal the still first, then hide the video, so no frame of bare
      // frame-background shows between the two.
      stage.classList.add("rested");
    }

    advance(state.world, dtMs, FIXED_DT);
    absorbReached(dt);

    // Stall backstop. If a body cannot reach the edge, `clearing` would otherwise hold forever
    // and take the scene and the video pause down with it.
    if (narrative.phase === "clearing") {
      state.clearing += dt;
      const stuck = state.world.bodies.length + state.sliding.length;
      if (state.clearing > CLEARING_LIMIT && stuck) {
        console.warn(`hero-panel: ${stuck} bubble(s) could not reach the panel edge in ${CLEARING_LIMIT}s; absorbing them so the sequence can finish`);
        absorbReached(dt, true);
      }
    }

    draw();

    // Terminal: the held frame is CSS, so the loop stops rather than idling.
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

  // If the rise area cannot be measured there is no world to run, and inventing one is what
  // caused the stall. Put the panel back to the plain still rather than animating against a
  // guess. The class has to go on first, because the rise area is display:none without it and
  // a display:none element measures zero.
  if (!layout()) {
    stage.classList.remove("animate");
    return null;
  }

  if (video) {
    // Autoplay is not in the markup: with script off the panel must stay a still, so the
    // element carries preload="none" and only starts here. A rejected play() (a browser that
    // declines muted autoplay) leaves the poster showing, which is still a sane panel.
    video.play().catch(() => {});
  }

  // Nothing should run while the tab is hidden or the hero is scrolled out of sight (on a phone it
  // is often below the fold), to save battery. Pause then, but never restart once the sequence has
  // already finished — coming back to the held frame must not schedule another frame, and must not
  // resume a video that has deliberately stopped.
  let onScreen = true;
  function sync() {
    if (document.hidden || !onScreen) {
      stop();
      if (video) video.pause();
    } else if (!isDone(narrative)) {
      start();
      if (video && !isFigureUp(narrative)) video.play().catch(() => {});
    }
  }
  document.addEventListener("visibilitychange", sync);
  if (typeof IntersectionObserver === "function") {
    new IntersectionObserver((entries) => {
      onScreen = entries[entries.length - 1].isIntersecting;
      sync();
    }).observe(stage);
  }
  let resizeTimer = 0;
  const relayout = () => {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(layout, 150);
  };
  window.addEventListener("resize", relayout);
  window.addEventListener("orientationchange", relayout);
  start();
  return { stop, start, narrative, state };
}
