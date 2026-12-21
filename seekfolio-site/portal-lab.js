// Portal prototype: jobs enter from the bottom, float up through the tank, are absorbed by
// the aperture at the top, and a (simulated) offer rises out above it.
//
// The engine is imported unchanged from bubbles-physics.js and the portal's own pure logic
// from portal-sim.js; this file only turns state into DOM and wires the controls.
//
// Importing logos.js also registers its capture-phase error listener, which removes a remote
// favicon that fails to load — the same behaviour the real app gets.
import { logoImg } from "./logos.js";
import { FIXED_DT, addBody, advance, createWorld, radiusFor, reducedMotionLayout, step } from "./bubbles-physics.js";
import {
  absorbed,
  createFeed,
  createOffer,
  createPortal,
  diagramBands,
  dueCount,
  entryPoint,
  funnelForce,
  groupJobs,
  offerLabel,
  pickKind,
  setFeedRate,
  stepOffers,
} from "./portal-sim.js";

const stage = document.querySelector("[data-stage]");
const roof = document.querySelector("[data-roof]");
const mouth = document.querySelector("[data-mouth]");
const tank = document.querySelector("[data-tank]");
const gooLayer = document.querySelector("[data-goo]");
const bubbleLayer = document.querySelector("[data-bubbles]");
const statusEl = document.querySelector("[data-lab-status]");
const liveEl = document.querySelector("[data-live]");
const tipEl = document.querySelector("[data-tip]");
const readoutEl = document.querySelector("[data-tune-readout]");

const still = matchMedia("(prefers-reduced-motion: reduce)");
// Retina caps out at 2: past that the goo filter rasterises far more pixels for no visible gain.
const DPR = Math.min(window.devicePixelRatio || 1, 2);
const snap = (v) => Math.round(v * DPR) / DPR;

const OFFER_LIFE = 3;

// Radius range the bubbles are drawn from, before the size multiplier. 16/38 has been the
// lab's look since it shipped, so a multiplier of 1 is exactly the current appearance and the
// slider can only ever be read as a deviation from it.
const BASE_R = { min: 16, max: 38 };

// ---- tuning ---------------------------------------------------------------------------------
// Every control the feel depends on, in one table: the physics used to be constants in this
// file and in createWorld, which meant nobody but us could change them. `apply` is what makes a
// value live — `opts` is mutated in place on the running world, so nothing restarts.
//
// The defaults here are the values the lab shipped with, so an untouched page and a page with
// every slider at its default are the same page.
const TUNING = {
  rate: { def: 1.5, fmt: (v) => `${v}/s`, apply: (v) => setFeedRate(state.feed, v) },
  buoy: { def: 170, fmt: (v) => String(v), apply: (v) => withWorld((w) => (w.opts.buoyancy = v)) },
  grav: { def: 34, fmt: (v) => String(v), apply: (v) => withWorld((w) => (w.opts.gravity = v)) },
  rest: { def: 0.68, fmt: (v) => v.toFixed(2), apply: (v) => withWorld((w) => (w.opts.restitution = v)) },
  // Read fresh by admit() every time, so lowering it does not evict bubbles already in the
  // air — the feed simply waits until the tank is back under the new ceiling.
  max: { def: 34, fmt: (v) => String(v) },
  // Read fresh by admit() too, so it changes the size of the next arrivals and leaves the
  // current crowd alone. Resizing live bodies would need the overlap solver re-run.
  size: { def: 1, fmt: (v) => `${v.toFixed(2)}x` },
};

// The live values. Seeded from the defaults, overwritten by the URL hash on load.
const tuning = Object.fromEntries(Object.entries(TUNING).map(([k, t]) => [k, t.def]));

function withWorld(fn) {
  if (state.world) fn(state.world);
}

// Fictional sample companies, matching the marks logos.js draws, plus plausible titles so a
// fake-mode offer card reads the same way a real one does.
const FAKE = [
  ["Tidepool Labs", 12, ["Senior Product Designer", "Data Engineer"]],
  ["Kestrel Works", 4, ["Staff Engineer", "Technical Writer"]],
  ["Common Ground", 7, ["Community Lead", "Product Manager"]],
  ["Lantern Health", 15, ["Clinical Data Analyst", "Backend Engineer"]],
  ["Northwind", 9, ["Platform Engineer", "SRE"]],
  ["Haven", 3, ["Design Engineer"]],
  ["Northstar Studio", 6, ["Motion Designer", "Art Director"]],
  ["Lumen Health", 11, ["Health Data Scientist"]],
  ["Juniper Bank", 8, ["Risk Analyst", "iOS Engineer"]],
  ["Orbit Labs", 18, ["Infrastructure Engineer", "Developer Advocate"]],
  ["Figma", 14, ["Senior Product Designer", "Design Engineer"]],
  ["Stripe", 21, ["Backend Engineer", "Product Manager"]],
  ["Linear", 3, ["Product Engineer"]],
  ["Ramp", 9, ["Frontend Engineer"]],
  ["Notion", 6, ["Software Engineer, Growth"]],
  ["Datadog", 7, ["Site Reliability Engineer"]],
  ["Cloudflare", 4, ["Systems Engineer"]],
  ["Reddit", 10, ["Staff Android Engineer"]],
];

const state = {
  world: null,
  portal: null,
  feed: createFeed(1.5),
  companies: [],
  queue: [],
  offers: [],
  offerNodes: new Map(),
  source: "fake",
  goo: true,
  threed: true, // the owner's latest word is "keep 3d", so it defaults on
  running: false,
  raf: 0,
  last: 0,
  absorbedCount: 0,
  seq: 0,
};

const fakeCompanies = () => FAKE.map(([company, count, titles]) => ({ company, count, domain: "", titles }));

function say(text) {
  statusEl.textContent = still.matches
    ? `${text} Reduced motion is on: static diagram, no animation.`
    : text;
}

// ---- DOM for one bubble (same approach and same exception as bubbles-lab.js) --------------

const COLOURS = ["#0E7C86", "#B4532A", "#2F6B3B", "#5B4636", "#C47F20", "#1F4E8C", "#7A3E8E"];
const hash = (s) => [...s].reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 7);

function makeBubble(row) {
  const el = document.createElement("button");
  el.type = "button";
  el.className = "bubble-body";
  // Every string from the API goes in as text or via setAttribute, never as markup.
  el.setAttribute("aria-label", `${row.company}, ${row.count} new job${row.count === 1 ? "" : "s"}`);

  // DOCUMENTED EXCEPTION to the "no innerHTML" rule. logoImg() returns an HTML string and is
  // the one piece of markup assigned this way on the page. It is safe because its output is
  // never composed from API text: either a data: SVG built from the hardcoded MARKS table in
  // logos.js, or a Google favicon URL whose host comes from plainHostname(domain) — the strict
  // dotted-label whitelist in job-fields.js, which rejects anything carrying a scheme, quote,
  // angle bracket, path or space. I verified that rejection with a hostile fixture. An
  // unrecognised company with no usable domain returns "" and falls through to the monogram.
  el.innerHTML = logoImg(row.company, row.domain);

  if (!el.firstElementChild) {
    el.style.background = COLOURS[hash(row.company) % COLOURS.length];
    const initials = document.createElement("span");
    initials.className = "initials";
    initials.textContent = row.company.slice(0, 2).toUpperCase();
    el.append(initials);
  }

  const blob = document.createElement("div");
  blob.className = "blob";
  return { el, blob };
}

// ---- sizing -------------------------------------------------------------------------------

function measure() {
  const t = tank.getBoundingClientRect();
  const r = roof.getBoundingClientRect();
  return {
    width: Math.max(320, Math.round(t.width)),
    height: Math.max(240, Math.round(t.height)),
    roofHeight: Math.max(80, Math.round(r.height)),
  };
}

function layOutPortal() {
  const { width, roofHeight } = measure();
  const aperture = Math.max(160, Math.min(380, Math.round(width * 0.42)));
  state.portal = createPortal({
    y: 0, // the top of the tank is the portal line
    width: aperture,
    centerX: width / 2,
    reach: 230,
    pull: 950,
    lift: 300,
  });
  mouth.style.width = `${aperture}px`;
  mouth.style.top = `${roofHeight}px`;
  const mouthBlob = gooLayer.querySelector(".blob-mouth");
  if (mouthBlob) {
    mouthBlob.style.width = `${aperture}px`;
    mouthBlob.style.left = `${Math.round(width / 2 - aperture / 2)}px`;
  }
}

// ---- build / reset -------------------------------------------------------------------------

function build(companies) {
  stop();
  gooLayer.replaceChildren();
  bubbleLayer.replaceChildren();
  roof.querySelectorAll(".offer-card").forEach((n) => n.remove());
  stage.querySelectorAll(".diagram-band, .diagram-arrow").forEach((n) => n.remove());
  stage.classList.remove("diagram");

  state.companies = companies;
  state.offers = [];
  state.offerNodes.clear();
  state.absorbedCount = 0;
  state.seq = 0;
  state.feed.carry = 0;

  const { width, height } = measure();
  // Built from the live tuning, not from literals, so Reset and a source switch both keep
  // whatever the owner has dialled in rather than snapping back to the shipped defaults.
  state.world = createWorld({
    width,
    height,
    buoyancy: tuning.buoy,
    gravity: tuning.grav,
    restitution: tuning.rest,
  });

  // A permanent wide blob at the mouth: with goo on, a rising bubble fuses into the portal.
  const mouthBlob = document.createElement("div");
  mouthBlob.className = "blob blob-mouth";
  gooLayer.append(mouthBlob);

  layOutPortal();

  // The feed cycles through companies, so the stream never runs dry.
  state.queue = companies.map((_, i) => i);

  // Reset lands here too, so it returns to the seeded state rather than an empty tank.
  if (still.matches) {
    renderDiagram();
  } else {
    seedTank();
    seedOffers();
  }
}

// Admits one job into the tank. With no argument it enters from below the floor, which is
// what the running feed does; `at` places it directly, which is how the tank is seeded.
function admit(at) {
  const world = state.world;
  if (!world || world.bodies.length >= tuning.max || !state.companies.length) return;
  const idx = state.queue.shift();
  state.queue.push(idx);
  const row = state.companies[idx];
  const maxCount = Math.max(1, ...state.companies.map((c) => c.count));
  const r = radiusFor(row.count, { min: BASE_R.min * tuning.size, max: BASE_R.max * tuning.size, maxCount });
  const spot = at || { ...entryPoint(state.portal, world.height, r), vy: -150 };

  const body = addBody(world, {
    id: `${row.company}-${state.seq++}`,
    company: row.company,
    count: row.count,
    r,
    x: Math.max(r, Math.min(world.width - r, spot.x)),
    y: spot.y,
    vy: spot.vy ?? 0,
  });
  const node = makeBubble(row);
  node.el.style.width = node.el.style.height = `${Math.round(r * 2)}px`;
  node.blob.style.width = node.blob.style.height = `${Math.round(r * 2)}px`;
  gooLayer.append(node.blob);
  bubbleLayer.append(node.el);
  // The engine builds its own body object and ignores unknown fields, so attaching the node
  // afterwards keeps rendering in step with the simulation without any index bookkeeping.
  body.node = node;
  body.row = row;
  return body;
}

// The tank is never blank: on load it already holds a resting set of jobs, so the page reads
// as working before anything is pressed. Start then begins the *flow* — feeding, rising,
// absorption and emission — rather than creating the bubbles from nothing.
function seedTank(count = 15) {
  const world = state.world;
  if (!world || !state.companies.length) return;

  // Settle with buoyancy and gravity off: the relaxation separates overlaps without the
  // pile drifting up into the portal before the owner has pressed anything.
  world.opts.buoyancy = 0;
  world.opts.gravity = 0;

  // A resting crowd across the lower two-thirds of the tank.
  const rows = 3;
  for (let i = 0; i < count; i++) {
    const col = i % Math.ceil(count / rows), row = Math.floor(i / Math.ceil(count / rows));
    admit({
      x: 40 + ((col + (row % 2) * 0.5) * (world.width - 80)) / Math.ceil(count / rows),
      y: world.height * 0.45 + row * (world.height * 0.17),
    });
  }

  // Two bubbles caught mid-passage in the mouth, so the aperture reads as something things
  // pass *through* on a static load rather than only once the simulation is running.
  // The y has to be set from the body's real radius, which radiusFor decides from the job
  // count: parking them 3px clear of the portal line is what keeps absorbed() false, so a
  // guessed radius would get the bigger ones eaten on the first frame after Start.
  for (const side of [-1, 1]) {
    const b = admit({ x: state.portal.centerX + side * 52, y: 0 });
    if (b) b.y = state.portal.y + b.r + 3;
  }

  for (let i = 0; i < 90; i++) step(world, FIXED_DT);
  // Restored from the live tuning rather than from values captured before the settle, so this
  // can never put back a number the owner has since changed on a slider.
  world.opts.buoyancy = tuning.buoy;
  world.opts.gravity = tuning.grav;
  for (const b of world.bodies) { b.vx = 0; b.vy = 0; }
  world.accumulator = 0;
  draw();
}

// ---- absorption and emission -----------------------------------------------------------------

// Builds an offer and its card. `age` lets a seeded offer start part-way through its life,
// so it keeps rising and fades out on the same clock as an emitted one.
function addOffer({ kind, title, company, x, y, age = 0 }) {
  const offer = createOffer({ id: `offer-${state.seq++}`, kind, title, company, x, y });
  offer.age = age;
  offer.opacity = Math.max(0, 1 - age / OFFER_LIFE);
  state.offers.push(offer);

  const card = document.createElement("div");
  card.className = `offer-card t-body-14${kind === "Offer" ? " offer" : ""}`;
  const k = document.createElement("span");
  k.className = "kind t-label-mono";
  k.textContent = kind; // text, never markup
  const rest = document.createElement("span");
  rest.textContent = [title, company].filter(Boolean).join(" · ");
  card.append(k, rest);
  roof.append(card);
  state.offerNodes.set(offer.id, card);
  return offer;
}

const titleFor = (row) =>
  row.titles && row.titles.length ? row.titles[Math.floor(Math.random() * row.titles.length)] : "";

function emitOffer(row) {
  const { width, roofHeight } = measure();
  const offer = addOffer({
    kind: pickKind(),
    title: titleFor(row),
    company: row.company,
    x: width / 2 + (Math.random() - 0.5) * 90,
    y: roofHeight,
  });
  // absorbedCount is incremented by absorbReached, where the absorption actually happens —
  // counting it here too would double every transit.
  // Announce it, so the output is not visual-only.
  liveEl.textContent = offerLabel(offer);
}

// The "out" half of the metaphor has to be legible on first paint too, so a couple of offers
// have already risen above the portal before anything has completed a transit. Their age is
// derived from how far they have travelled, so they expire on the normal clock and are
// replaced by emitted ones instead of lingering. They are not announced (nothing just
// happened) and deliberately do not touch absorbedCount — nothing was actually absorbed.
function seedOffers() {
  const { width, roofHeight } = measure();
  const picks = state.companies.slice(0, 2);
  picks.forEach((row, i) => {
    const y = roofHeight * (i === 0 ? 0.34 : 0.62);
    addOffer({
      kind: i === 0 ? "Offer" : "Interview",
      title: titleFor(row),
      company: row.company,
      x: width / 2 + (i === 0 ? -64 : 58),
      y,
      age: (roofHeight - y) / 54, // the same rise speed stepOffers uses
    });
  });
  draw();
}

function absorbReached() {
  const world = state.world;
  for (let i = world.bodies.length - 1; i >= 0; i--) {
    const b = world.bodies[i];
    if (!absorbed(b, state.portal)) continue;
    b.node.el.remove();
    b.node.blob.remove();
    world.bodies.splice(i, 1);
    state.absorbedCount++;
    emitOffer(b.row);
  }
}

// ---- the loop ---------------------------------------------------------------------------

function draw() {
  for (const b of state.world.bodies) {
    const t = `translate(${snap(b.x - b.r)}px, ${snap(b.y - b.r)}px)`;
    b.node.el.style.transform = t;
    b.node.blob.style.transform = t;
  }
  for (const o of state.offers) {
    const card = state.offerNodes.get(o.id);
    if (!card) continue;
    card.style.transform = `translate(${snap(o.x)}px, ${snap(o.y)}px) translateX(-50%)`;
    card.style.opacity = String(o.opacity);
  }
}

function frame(now) {
  state.raf = requestAnimationFrame(frame);
  const dtMs = state.last ? Math.min(now - state.last, 250) : 16;
  state.last = now;
  const dt = dtMs / 1000;

  // Jobs in.
  for (let n = dueCount(state.feed, dt); n > 0; n--) admit();

  // Suction near the portal, then the engine's own fixed-timestep integration.
  for (const b of state.world.bodies) {
    const f = funnelForce(b, state.portal);
    b.vx += f.ax * dt;
    b.vy += f.ay * dt;
  }
  advance(state.world, dtMs, FIXED_DT);
  absorbReached();

  // Offers out.
  const before = state.offers;
  state.offers = stepOffers(before, dt, { speed: 54, life: OFFER_LIFE });
  if (state.offers.length !== before.length) {
    const alive = new Set(state.offers.map((o) => o.id));
    for (const [id, card] of state.offerNodes) {
      if (!alive.has(id)) { card.remove(); state.offerNodes.delete(id); }
    }
  }

  draw();
}

function start() {
  if (still.matches || state.raf) return;
  state.running = true;
  state.last = 0;
  state.raf = requestAnimationFrame(frame);
}

function stop() {
  cancelAnimationFrame(state.raf);
  state.raf = 0;
}

function setRunning(on) {
  state.running = on;
  if (on) start();
  else stop();
  const btn = document.querySelector('[data-lab="run"]');
  if (!btn) return;
  if (still.matches) {
    // Nothing to pause or resume: the loop never starts under reduced motion, so a live
    // control here would be a lie.
    btn.textContent = "Animation off";
    btn.disabled = true;
    btn.setAttribute("aria-pressed", "true");
    return;
  }
  btn.disabled = false;
  btn.textContent = on ? "Pause" : "Resume";
  // "pressed" reads as the pause being engaged, so it is true while the sim is halted.
  btn.setAttribute("aria-pressed", String(!on));
}

// The page runs on load, so this is the one place that decides it. Gated on reduced motion
// rather than bolted in front of it: with motion reduced nothing starts at all.
function autoRun() {
  setRunning(!still.matches);
}

// ---- reduced motion: a static, legible diagram --------------------------------------------

function renderDiagram() {
  stop();
  stage.classList.add("diagram");
  const { width, height, roofHeight } = measure();
  const total = roofHeight + height;

  for (const band of diagramBands()) {
    const el = document.createElement("div");
    el.className = "diagram-band";
    el.style.top = `${Math.round(band.from * total)}px`;
    el.style.height = `${Math.round((band.to - band.from) * total)}px`;
    const label = document.createElement("span");
    label.className = "label t-label-mono";
    label.textContent = band.label; // text only
    el.append(label);
    stage.append(el);
  }
  const arrow = document.createElement("div");
  arrow.className = "diagram-arrow";
  stage.append(arrow);

  // A still row of bubbles in the tank band, and a couple of still offer cards above.
  const shown = state.companies.slice(0, 12);
  shown.forEach((row) => {
    const node = makeBubble(row);
    bubbleLayer.append(node.el);
    gooLayer.append(node.blob);
  });
  const cells = reducedMotionLayout(
    shown.map((row, i) => ({ id: i, company: row.company, count: row.count, state: "idle" })),
    width,
    Math.round(height * 0.62),
    14,
  );
  const nodes = [...bubbleLayer.children];
  cells.forEach((c, i) => {
    const el = nodes[i];
    el.style.width = el.style.height = `${Math.round(c.r * 2)}px`;
    el.style.transform = `translate(${Math.round(c.x - c.r)}px, ${Math.round(c.y - c.r + height * 0.2)}px)`;
  });
  gooLayer.replaceChildren(); // no blobs in the static diagram: the filter is motion dressing

  shown.slice(0, 2).forEach((row, i) => {
    const card = document.createElement("div");
    card.className = "offer-card t-body-14";
    const k = document.createElement("span");
    k.className = "kind t-label-mono";
    k.textContent = i === 0 ? "Offer" : "Interview";
    const rest = document.createElement("span");
    rest.textContent = [(row.titles || [])[0], row.company].filter(Boolean).join(" · ");
    card.append(k, rest);
    card.style.transform = `translate(${Math.round(width / 2)}px, ${30 + i * 38}px) translateX(-50%)`;
    roof.append(card);
  });
}

// ---- data ---------------------------------------------------------------------------------

async function setSource(source) {
  setRunning(false);
  if (source === "fake") {
    state.source = "fake";
    build(fakeCompanies());
    say(`Fake data: ${state.companies.length} sample companies feeding the portal.`);
    autoRun();
    return;
  }
  say("Loading /api/jobs…");
  try {
    const res = await fetch("/api/jobs");
    if (!res.ok) throw new Error(`/api/jobs returned ${res.status}`);
    const data = await res.json();
    const rows = groupJobs(Array.isArray(data.jobs) ? data.jobs : []);
    if (!rows.length) throw new Error("no postings in the last 7 days");
    state.source = "real";
    build(rows);
    say(`Real data: ${rows.length} companies with postings in the last 7 days.`);
    autoRun();
  } catch (err) {
    // Never leave a blank stage: fall back to fake data and say so out loud.
    state.source = "fake";
    build(fakeCompanies());
    say(`Could not load real jobs (${err.message}). Showing fake data instead.`);
    autoRun();
  }
}

// ---- events ---------------------------------------------------------------------------------

document.addEventListener("click", (e) => {
  const control = e.target.closest("[data-lab]");
  if (control) {
    const action = control.dataset.lab;
    if (action === "run") setRunning(!state.running);
    else if (action === "reset") setSource(state.source);
    else if (action === "goo") {
      state.goo = !state.goo;
      gooLayer.classList.toggle("on", state.goo);
      control.setAttribute("aria-pressed", String(state.goo));
    } else if (action === "threed") {
      // Gates only the spherical shading. The cast shadow is on .bubble-body itself, so it
      // survives in both states — flat circles still sit above the tank.
      state.threed = !state.threed;
      tank.classList.toggle("threed", state.threed);
      control.setAttribute("aria-pressed", String(state.threed));
    } else if (action === "source") setSource(state.source === "real" ? "fake" : "real");
    return;
  }
  const bubble = e.target.closest(".bubble-body");
  if (bubble) showTip(bubble);
  else tipEl.hidden = true;
});

function showTip(el) {
  const body = state.world.bodies.find((b) => b.node.el === el);
  if (!body) return;
  tipEl.textContent = `${body.row.company} — ${body.count} new job${body.count === 1 ? "" : "s"} in the last 7 days (${state.source} data). Rising toward the portal.`;
  tipEl.hidden = false;
  const { width } = measure();
  tipEl.style.left = `${Math.max(8, Math.min(width - 236, body.x - 110))}px`;
  tipEl.style.top = `${Math.max(8, body.y - body.r - 56)}px`;
}

document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") tipEl.hidden = true;
});

// ---- tuning controls ------------------------------------------------------------------------
// One handler for every slider. Each input carries its own key, so adding a control is a line of
// markup plus a row in TUNING, with nothing to keep in sync by hand.
function tuneInput(key) {
  return document.querySelector(`[data-tune="${key}"]`);
}

// Pushes one value into the sim, its slider, its number and the shared readout.
function applyTuning(key, value, { moveSlider = true } = {}) {
  const spec = TUNING[key];
  if (!spec) return;
  tuning[key] = value;
  spec.apply?.(value);

  const input = tuneInput(key);
  if (input && moveSlider) input.value = String(value);
  const out = document.querySelector(`[data-tune-out="${key}"]`);
  // textContent, never innerHTML: these are numbers, but the rule is the rule.
  if (out) out.textContent = spec.fmt(value);
}

// Clamped to the slider's own range, so a hand-edited hash cannot put the sim somewhere the
// controls can't represent — a value off the end of a track would be invisible and unrecoverable.
function readTuning(key, raw) {
  const input = tuneInput(key);
  const n = Number(raw);
  if (!Number.isFinite(n)) return TUNING[key].def;
  if (!input) return n;
  return Math.min(Number(input.max), Math.max(Number(input.min), n));
}

function tuningQuery() {
  return Object.keys(TUNING).map((k) => `${k}=${tuning[k]}`).join("&");
}

// The whole point of the exercise: the live settings are readable back as exact numbers, by URL
// or by screenshot, with nothing transcribed by hand. replaceState rather than assigning
// location.hash, which would push a history entry on every slider tick.
function publishTuning() {
  if (readoutEl) {
    readoutEl.textContent = Object.keys(TUNING)
      .map((k) => `${k}=${TUNING[k].fmt(tuning[k])}`)
      .join("  ·  ");
  }
  history.replaceState(null, "", `#${tuningQuery()}`);
}

function loadTuningFromHash() {
  const params = new URLSearchParams(location.hash.replace(/^#/, ""));
  for (const key of Object.keys(TUNING)) {
    const raw = params.get(key);
    applyTuning(key, raw === null ? TUNING[key].def : readTuning(key, raw));
  }
  publishTuning();
}

document.addEventListener("input", (e) => {
  const key = e.target?.dataset?.tune;
  if (!key) return;
  // The slider is already where the pointer put it; moving it again mid-drag fights the drag.
  applyTuning(key, readTuning(key, e.target.value), { moveSlider: false });
  publishTuning();
});

// A pasted or edited URL applies without a reload, which is how a handed-over setting arrives.
window.addEventListener("hashchange", loadTuningFromHash);

tank.addEventListener("pointermove", (e) => {
  const r = tank.getBoundingClientRect();
  state.world.pointer = { x: e.clientX - r.left, y: e.clientY - r.top, active: true };
});
tank.addEventListener("pointerleave", () => {
  state.world.pointer.active = false;
});

// Nothing should run while the tab is hidden.
document.addEventListener("visibilitychange", () => {
  if (document.hidden) stop();
  else if (state.running) start();
});

still.addEventListener("change", () => (still.matches ? (setRunning(false), build(state.companies)) : setSource(state.source)));

let resizeTimer = 0;
window.addEventListener("resize", () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => {
    const { width, height } = measure();
    state.world.width = width;
    state.world.height = height;
    layOutPortal();
    if (still.matches) build(state.companies);
  }, 150);
});

// Tuning before the first build, so createWorld is handed the hash's values rather than being
// built on the defaults and corrected a frame later.
loadTuningFromHash();
setSource("fake");
