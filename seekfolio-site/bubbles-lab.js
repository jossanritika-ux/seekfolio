// Prototype page for a physics-based "Popping up now" area. Throwaway: nothing imports this.
// The simulation itself lives in bubbles-physics.js (pure, unit-tested); this file only turns
// bodies into DOM and wires the demo controls.
//
// Importing logos.js also registers its capture-phase error listener, which removes a remote
// favicon that fails to load — the same behaviour the real app gets.
import { logoImg } from "./logos.js";
import {
  FIXED_DT,
  addBody,
  advance,
  createWorld,
  radiusFor,
  reducedMotionLayout,
  releaseFromBottom,
} from "./bubbles-physics.js";

const tank = document.querySelector("[data-tank]");
const gooLayer = document.querySelector("[data-goo]");
const bubbleLayer = document.querySelector("[data-bubbles]");
const statusEl = document.querySelector("[data-lab-status]");
const tipEl = document.querySelector("[data-tip]");

const still = matchMedia("(prefers-reduced-motion: reduce)");
// Retina caps out at 2: past that the goo filter rasterises far more pixels for no visible gain.
const DPR = Math.min(window.devicePixelRatio || 1, 2);
const snap = (v) => Math.round(v * DPR) / DPR; // whole device pixels, so moving bubbles don't resample

// Fictional sample companies — the same names logos.js draws original marks for, so the fake
// mode shows real artwork instead of empty circles.
const FAKE = [
  ["Tidepool Labs", 12], ["Kestrel Works", 4], ["Common Ground", 7], ["Alder Studio", 2],
  ["Lantern Health", 15], ["Northwind", 9], ["Haven", 3], ["Northstar Studio", 6],
  ["Lumen Health", 11], ["Fernway", 1], ["Juniper Bank", 8], ["Marlow", 5],
  ["Orbit Labs", 18], ["Pinewood", 2], ["Figma", 14], ["Stripe", 21], ["Linear", 3],
  ["Ramp", 9], ["Notion", 6], ["Datadog", 7], ["Cloudflare", 4], ["Discord", 2],
  ["Asana", 5], ["Duolingo", 8], ["Reddit", 10], ["Lyft", 3], ["Dropbox", 6],
  ["Coinbase", 4], ["MongoDB", 7], ["Expedia", 32],
];

const state = { world: null, nodes: [], goo: true, threed: true, source: "fake", raf: 0, last: 0, companies: [] };

// ---- data -------------------------------------------------------------------------------

const fakeCompanies = () => FAKE.map(([company, count]) => ({ company, count, domain: "" }));

// Same posted-date handling as bubbles.js: some boards give a date with no time.
function postedMs(posted) {
  const s = String(posted || "");
  if (!s) return NaN;
  return new Date(/^\d{4}-\d{2}-\d{2}$/.test(s) ? `${s}T00:00:00` : s).getTime();
}

// "New" = postings from the last 7 days, grouped by company.
function groupRecent(jobs, now = Date.now()) {
  const week = 7 * 24 * 60 * 60 * 1000;
  const by = new Map();
  for (const j of jobs) {
    const company = typeof j.company === "string" ? j.company.trim() : "";
    if (!company) continue;
    const t = postedMs(j.posted);
    if (Number.isNaN(t) || now - t > week || t > now + 60_000) continue;
    const row = by.get(company) || { company, count: 0, domain: "" };
    row.count++;
    if (!row.domain && typeof j.logoDomain === "string") row.domain = j.logoDomain;
    by.set(company, row);
  }
  return [...by.values()].sort((a, b) => b.count - a.count).slice(0, 60);
}

async function realCompanies() {
  const res = await fetch("/api/jobs");
  if (!res.ok) throw new Error(`/api/jobs returned ${res.status}`);
  const data = await res.json();
  const rows = groupRecent(Array.isArray(data.jobs) ? data.jobs : []);
  if (!rows.length) throw new Error("no postings in the last 7 days");
  return rows;
}

// The reduced-motion note is appended rather than written separately, so a later data status
// cannot clobber it.
function say(text) {
  statusEl.textContent = still.matches ? `${text} Reduced motion is on: still grid, no animation.` : text;
}

// ---- DOM for one body -------------------------------------------------------------------

const COLOURS = ["#0E7C86", "#B4532A", "#2F6B3B", "#5B4636", "#C47F20", "#1F4E8C", "#7A3E8E"];
const hash = (s) => [...s].reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 7);

function makeBubble(row) {
  const el = document.createElement("button");
  el.type = "button";
  el.className = "bubble-body";
  // Every string from the API goes in as text or via setAttribute, never as markup.
  el.setAttribute("aria-label", `${row.company}, ${row.count} new job${row.count === 1 ? "" : "s"}`);

  // DOCUMENTED EXCEPTION to the "no innerHTML" rule. logoImg() returns an HTML string, and it
  // is the one piece of markup assigned this way on the page. It is safe here because its
  // output is never composed from API text: either a data: SVG built from the hardcoded MARKS
  // table in logos.js, or a Google favicon URL whose host comes from plainHostname(domain) —
  // a strict /^[a-z0-9-]+(\.[a-z0-9-]+)+$/i whitelist in job-fields.js that rejects anything
  // with a scheme, quote, angle bracket, path or space. An unrecognised company with no usable
  // domain returns "" and we fall through to the monogram below.
  el.innerHTML = logoImg(row.company, row.domain);

  if (!el.firstElementChild) {
    el.style.background = COLOURS[hash(row.company) % COLOURS.length];
    const initials = document.createElement("span");
    initials.className = "initials";
    initials.textContent = row.company.slice(0, 2).toUpperCase();
    el.append(initials);
  }

  const badge = document.createElement("span");
  badge.className = "bubble-badge";
  badge.hidden = true;
  el.append(badge);

  const blob = document.createElement("div");
  blob.className = "blob";
  return { el, blob, badge };
}

function applyState(node, body) {
  for (const el of [node.el, node.blob]) {
    el.classList.toggle("queued", body.state === "queued");
    el.classList.toggle("crawling", body.state === "crawling");
    el.classList.toggle("done", body.state === "done");
  }
  node.badge.hidden = body.state !== "done";
  if (body.state === "done") node.badge.textContent = `+${body.count}`;
}

// ---- building and drawing ----------------------------------------------------------------

function size() {
  const r = tank.getBoundingClientRect();
  return { width: Math.max(320, Math.round(r.width)), height: Math.max(240, Math.round(r.height)) };
}

function build(companies, initialState = "idle") {
  cancelAnimationFrame(state.raf);
  state.raf = 0;
  gooLayer.replaceChildren();
  bubbleLayer.replaceChildren();
  state.nodes = [];
  state.companies = companies;

  const { width, height } = size();
  const maxCount = Math.max(1, ...companies.map((c) => c.count));
  const world = createWorld({ width, height });
  state.world = world;

  companies.forEach((row, i) => {
    const r = radiusFor(row.count, { min: 18, max: 46, maxCount });
    const body = addBody(world, {
      id: `${row.company}-${i}`,
      company: row.company,
      count: row.count,
      state: initialState,
      r,
      x: r + ((i * 97) % Math.max(1, width - 2 * r)),
      y: r + ((i * 61) % Math.max(1, height - 2 * r)),
      phase: i * 0.7,
    });
    const node = makeBubble(row);
    node.el.dataset.index = String(i);
    node.el.style.width = node.el.style.height = `${Math.round(r * 2)}px`;
    node.blob.style.width = node.blob.style.height = `${Math.round(r * 2)}px`;
    gooLayer.append(node.blob);
    bubbleLayer.append(node.el);
    state.nodes.push(node);
    applyState(node, body);
  });

  if (still.matches) drawStill();
  else start();
}

function draw() {
  const bodies = state.world.bodies;
  for (let i = 0; i < bodies.length; i++) {
    const b = bodies[i], n = state.nodes[i];
    const t = `translate(${snap(b.x - b.r)}px, ${snap(b.y - b.r)}px)`;
    n.el.style.transform = t;
    n.blob.style.transform = t;
  }
}

// prefers-reduced-motion: no loop, no transitions — a still, tidy grid.
function drawStill() {
  const { width, height } = size();
  const cells = reducedMotionLayout(state.world.bodies, width, height, 12);
  cells.forEach((c, i) => {
    const n = state.nodes[i];
    n.el.style.width = n.el.style.height = `${Math.round(c.r * 2)}px`;
    n.blob.style.width = n.blob.style.height = `${Math.round(c.r * 2)}px`;
    const t = `translate(${Math.round(c.x - c.r)}px, ${Math.round(c.y - c.r)}px)`;
    n.el.style.transform = t;
    n.blob.style.transform = t;
  });
}

function frame(now) {
  state.raf = requestAnimationFrame(frame);
  const dt = state.last ? now - state.last : 16;
  state.last = now;
  advance(state.world, dt, FIXED_DT);
  draw();
}

function start() {
  if (still.matches || state.raf) return;
  state.last = 0;
  state.raf = requestAnimationFrame(frame);
}

function stop() {
  cancelAnimationFrame(state.raf);
  state.raf = 0;
}

// ---- demo controls -----------------------------------------------------------------------

let crawlTimers = [];

function clearCrawl() {
  crawlTimers.forEach(clearTimeout);
  crawlTimers = [];
}

// Entirely fabricated progress: queued -> crawling -> done, one company at a time.
// There is no crawl-progress endpoint; this exists only to show the four visual states.
function simulateCrawl() {
  clearCrawl();
  const bodies = state.world.bodies;
  bodies.forEach((b, i) => {
    b.state = "queued";
    applyState(state.nodes[i], b);
  });
  say("Simulated crawl running — fabricated progress, no crawler is involved.");
  bodies.forEach((b, i) => {
    const at = 150 + i * 260;
    crawlTimers.push(setTimeout(() => {
      b.state = "crawling";
      applyState(state.nodes[i], b);
    }, at));
    crawlTimers.push(setTimeout(() => {
      b.state = "done";
      applyState(state.nodes[i], b);
      releaseFromBottom(state.world, b); // pops up from the floor and shoves the pile aside
    }, at + 900));
  });
  crawlTimers.push(setTimeout(() => say("Simulated crawl finished. Still not real crawler data."), 150 + bodies.length * 260 + 1200));
}

async function setSource(source) {
  clearCrawl();
  if (source === "fake") {
    state.source = "fake";
    build(fakeCompanies());
    say(`Fake data: ${state.companies.length} sample companies.`);
    return;
  }
  say("Loading /api/jobs…");
  try {
    const rows = await realCompanies();
    state.source = "real";
    build(rows);
    say(`Real data: ${rows.length} companies with postings in the last 7 days.`);
  } catch (err) {
    // Never leave a blank tank: fall back to fake data and say so out loud.
    state.source = "fake";
    build(fakeCompanies());
    say(`Could not load real jobs (${err.message}). Showing fake data instead.`);
  }
}

function showTip(index) {
  const row = state.companies[index];
  const body = state.world.bodies[index];
  if (!row || !body) return;
  tipEl.textContent = `${row.company} — ${row.count} new job${row.count === 1 ? "" : "s"} in the last 7 days (${state.source} data, ${body.state}).`;
  tipEl.hidden = false;
  const { width } = size();
  tipEl.style.left = `${Math.max(8, Math.min(width - 236, body.x - 110))}px`;
  tipEl.style.top = `${Math.max(8, body.y - body.r - 56)}px`;
}

document.addEventListener("click", (e) => {
  const control = e.target.closest("[data-lab]");
  if (control) {
    const action = control.dataset.lab;
    if (action === "crawl") simulateCrawl();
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
  if (bubble) showTip(Number(bubble.dataset.index));
  else tipEl.hidden = true;
});

document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") tipEl.hidden = true;
});

tank.addEventListener("pointermove", (e) => {
  const r = tank.getBoundingClientRect();
  state.world.pointer = { x: e.clientX - r.left, y: e.clientY - r.top, active: true };
});
tank.addEventListener("pointerleave", () => {
  state.world.pointer.active = false;
});

// Nothing should run while the tab is hidden: the accumulator would only be thrown away.
document.addEventListener("visibilitychange", () => {
  if (document.hidden) stop();
  else start();
});

still.addEventListener("change", () => (still.matches ? (stop(), drawStill()) : start()));

let resizeTimer = 0;
window.addEventListener("resize", () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => {
    const { width, height } = size();
    state.world.width = width;
    state.world.height = height;
    if (still.matches) drawStill();
  }, 150);
});

setSource("fake");
